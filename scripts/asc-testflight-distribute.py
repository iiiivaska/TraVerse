#!/usr/bin/env python3
"""App Store Connect API v1 client for TestFlight build numbering & distribution.

Zero external pip dependencies: uses Python 3 stdlib + system `openssl` for ES256 JWT.

Subcommands:
  next-build-number   Compute next monotonic CFBundleVersion from App Store Connect
  distribute          Poll VALID state, set Export Compliance, update What to Test
                      (ru + en-US), attach Beta Group, and optionally submit Beta Review
"""

from __future__ import annotations

import argparse
import base64
import json
import os
import plistlib
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Sequence, Tuple

ASC_API_BASE = "https://api.appstoreconnect.apple.com"
APPLE_WHATS_NEW_MAX_CHARS = 4000
JWT_MAX_LIFETIME_SEC = 1200  # Apple ASC hard cap: 20 minutes
JWT_REFRESH_AFTER_SEC = 600  # Refresh during long build-processing polls

HttpFn = Callable[[str, str, Dict[str, str], Optional[bytes], float], Tuple[int, str]]
SleepFn = Callable[[float], None]
TimeFn = Callable[[], float]


class AscApiError(RuntimeError):
    def __init__(
        self,
        status: int,
        method: str,
        path: str,
        errors: List[Dict[str, Any]],
        raw_body: str = "",
    ) -> None:
        self.status = status
        self.method = method
        self.path = path
        self.errors = errors
        self.raw_body = raw_body
        detail = "; ".join(
            f"{e.get('code', 'ERROR')}: {e.get('detail') or e.get('title') or ''}".strip(": ")
            for e in errors
        )
        if not detail:
            detail = raw_body[:300] or "unknown error"
        super().__init__(f"ASC API {method} {path} failed with HTTP {status}: {detail}")


def b64url_encode(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def b64url_decode(segment: str) -> bytes:
    pad = "=" * ((4 - (len(segment) % 4)) % 4)
    return base64.urlsafe_b64decode((segment + pad).encode("ascii"))


def _read_asn1_length(data: bytes, offset: int) -> Tuple[int, int]:
    if offset >= len(data):
        raise ValueError("Truncated ASN.1 length")
    first = data[offset]
    offset += 1
    if first < 0x80:
        return first, offset
    num_octets = first & 0x7F
    if num_octets == 0 or offset + num_octets > len(data):
        raise ValueError("Invalid ASN.1 long-form length")
    length = int.from_bytes(data[offset : offset + num_octets], "big")
    return length, offset + num_octets


def _normalize_ecdsa_coord(raw_int: bytes, coord_size: int) -> bytes:
    if not raw_int:
        raise ValueError("Empty ASN.1 INTEGER coordinate")
    if raw_int[0] & 0x80:
        raise ValueError("ASN.1 ECDSA coordinate must be positive")
    # ASN.1 prepends 0x00 when MSB is 1 (33 bytes for P-256); short values (<32 bytes) need left zero-padding.
    stripped = raw_int.lstrip(b"\x00")
    if len(stripped) > coord_size:
        raise ValueError(
            f"ECDSA coordinate exceeds {coord_size} bytes after trimming sign byte ({len(stripped)} bytes)"
        )
    return stripped.rjust(coord_size, b"\x00")


def der_ecdsa_to_p1363(der_sig: bytes, coord_size: int = 32) -> bytes:
    """Convert ASN.1 DER ECDSA signature (SEQUENCE { INTEGER r, INTEGER s }) to raw R||S."""
    if not der_sig or der_sig[0] != 0x30:
        raise ValueError("DER signature does not start with ASN.1 SEQUENCE (0x30)")
    seq_len, pos = _read_asn1_length(der_sig, 1)
    if pos + seq_len != len(der_sig):
        raise ValueError(
            f"DER SEQUENCE length mismatch (expected {pos + seq_len} bytes, got {len(der_sig)})"
        )

    coords: List[bytes] = []
    for _ in range(2):
        if pos >= len(der_sig) or der_sig[pos] != 0x02:
            raise ValueError("Expected ASN.1 INTEGER (0x02) inside ECDSA signature")
        int_len, pos = _read_asn1_length(der_sig, pos + 1)
        if pos + int_len > len(der_sig):
            raise ValueError("Truncated ASN.1 INTEGER inside ECDSA signature")
        raw_coord = der_sig[pos : pos + int_len]
        pos += int_len
        coords.append(_normalize_ecdsa_coord(raw_coord, coord_size))

    if pos != len(der_sig):
        raise ValueError("Unexpected trailing bytes after DER ECDSA signature")

    return coords[0] + coords[1]


def _encode_asn1_length(length: int) -> bytes:
    if length < 0x80:
        return bytes([length])
    encoded = length.to_bytes((length.bit_length() + 7) // 8, "big")
    return bytes([0x80 | len(encoded)]) + encoded


def _encode_asn1_integer(raw_coord: bytes) -> bytes:
    stripped = raw_coord.lstrip(b"\x00") or b"\x00"
    if stripped[0] & 0x80:
        stripped = b"\x00" + stripped
    return b"\x02" + _encode_asn1_length(len(stripped)) + stripped


def p1363_to_der_ecdsa(raw_sig: bytes, coord_size: int = 32) -> bytes:
    """Convert IEEE P1363 raw R||S signature back to ASN.1 DER (used for verification/tests)."""
    if len(raw_sig) != coord_size * 2:
        raise ValueError(f"Expected {coord_size * 2}-byte raw ECDSA signature, got {len(raw_sig)}")
    r_der = _encode_asn1_integer(raw_sig[:coord_size])
    s_der = _encode_asn1_integer(raw_sig[coord_size:])
    body = r_der + s_der
    return b"\x30" + _encode_asn1_length(len(body)) + body


def generate_asc_jwt(
    key_id: str,
    issuer_id: str,
    private_key_path: Path,
    now_ts: Optional[int] = None,
    lifetime_sec: int = 900,
) -> str:
    """Sign an App Store Connect API v1 ES256 JWT using system `openssl`."""
    if not key_id.strip():
        raise ValueError("Missing ASC key_id")
    if not issuer_id.strip():
        raise ValueError("Missing ASC issuer_id")
    if not private_key_path.is_file():
        raise FileNotFoundError(f"ASC private key (.p8) not found: {private_key_path}")

    issued_at = int(time.time()) if now_ts is None else int(now_ts)
    ttl = max(60, min(int(lifetime_sec), JWT_MAX_LIFETIME_SEC))
    header = {"alg": "ES256", "kid": key_id.strip(), "typ": "JWT"}
    payload = {
        "iss": issuer_id.strip(),
        "iat": issued_at,
        "exp": issued_at + ttl,
        "aud": "appstoreconnect-v1",
    }

    header_b64 = b64url_encode(json.dumps(header, separators=(",", ":")).encode("utf-8"))
    payload_b64 = b64url_encode(json.dumps(payload, separators=(",", ":")).encode("utf-8"))
    signing_input = f"{header_b64}.{payload_b64}".encode("ascii")

    proc = subprocess.run(
        ["openssl", "dgst", "-sha256", "-sign", str(private_key_path)],
        input=signing_input,
        capture_output=True,
        check=False,
    )
    if proc.returncode != 0:
        err = proc.stderr.decode("utf-8", errors="replace").strip()
        raise RuntimeError(f"openssl ES256 signing failed (exit {proc.returncode}): {err}")

    raw_sig = der_ecdsa_to_p1363(proc.stdout, coord_size=32)
    return f"{header_b64}.{payload_b64}.{b64url_encode(raw_sig)}"


def truncate_whats_new(text: str, max_chars: int = APPLE_WHATS_NEW_MAX_CHARS) -> str:
    limit = min(max(1, max_chars), APPLE_WHATS_NEW_MAX_CHARS)
    cleaned = text.replace("\r\n", "\n").replace("\r", "\n").strip()
    if len(cleaned) <= limit:
        return cleaned
    if limit == 1:
        return cleaned[:1]
    return cleaned[: limit - 1].rstrip() + "…"


def _default_http(
    method: str,
    url: str,
    headers: Dict[str, str],
    body_bytes: Optional[bytes],
    timeout: float,
) -> Tuple[int, str]:
    req = urllib.request.Request(url, data=body_bytes, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            status = getattr(resp, "status", 200)
            body = resp.read().decode("utf-8", errors="replace")
            return int(status), body
    except urllib.error.HTTPError as exc:
        body = ""
        try:
            body = exc.read().decode("utf-8", errors="replace")
        except Exception:
            pass
        return int(exc.code), body


class AscClient:
    def __init__(
        self,
        token_provider: Callable[[], str],
        base_url: str = ASC_API_BASE,
        http_fn: HttpFn = _default_http,
        timeout: float = 30.0,
        sleep_fn: SleepFn = time.sleep,
        time_fn: TimeFn = time.time,
    ) -> None:
        self._token_provider = token_provider
        self._base_url = base_url.rstrip("/")
        self._http_fn = http_fn
        self._timeout = timeout
        self._sleep_fn = sleep_fn
        self._time_fn = time_fn
        self._cached_token: Optional[str] = None
        self._token_issued_at: float = 0.0

    def _get_token(self) -> str:
        now = self._time_fn()
        if self._cached_token is None or (now - self._token_issued_at) >= JWT_REFRESH_AFTER_SEC:
            self._cached_token = self._token_provider()
            self._token_issued_at = now
        return self._cached_token

    def request(
        self,
        method: str,
        path_or_url: str,
        payload: Optional[Dict[str, Any]] = None,
        allow_statuses: Sequence[int] = (),
        max_retries: int = 2,
    ) -> Tuple[int, Dict[str, Any]]:
        if path_or_url.startswith("http://") or path_or_url.startswith("https://"):
            url = path_or_url
            display_path = urllib.parse.urlsplit(url).path
        else:
            url = f"{self._base_url}{path_or_url}"
            display_path = path_or_url

        body_bytes = json.dumps(payload).encode("utf-8") if payload is not None else None
        attempts = max_retries + 1 if method.upper() == "GET" else 1

        for attempt in range(attempts):
            headers = {
                "Authorization": f"Bearer {self._get_token()}",
                "Accept": "application/json",
            }
            if body_bytes is not None:
                headers["Content-Type"] = "application/json"

            status, raw_body = self._http_fn(method.upper(), url, headers, body_bytes, self._timeout)
            parsed: Dict[str, Any] = {}
            if raw_body.strip():
                try:
                    loaded = json.loads(raw_body)
                    if isinstance(loaded, dict):
                        parsed = loaded
                except json.JSONDecodeError:
                    parsed = {}

            if 200 <= status < 300 or status in allow_statuses:
                return status, parsed

            if status in (429, 500, 502, 503, 504) and attempt + 1 < attempts:
                self._sleep_fn(float(2**attempt))
                continue

            errors = parsed.get("errors") if isinstance(parsed.get("errors"), list) else []
            raise AscApiError(status, method.upper(), display_path, errors, raw_body)

        raise RuntimeError(f"Unexpected retry loop exit for {method} {display_path}")


def compute_next_build_number(
    client: AscClient,
    app_id: str,
    min_build: int = 2,
    max_pages: int = 10,
) -> Dict[str, Any]:
    """Scan app builds via ASC API (paginated) and return max(max_asc_build, min_build) + 1."""
    max_asc_build = 0
    builds_scanned = 0
    next_url: Optional[str] = (
        f"/v1/builds?filter[app]={urllib.parse.quote(app_id)}&sort=-uploadedDate&limit=200"
    )
    pages = 0

    while next_url and pages < max_pages:
        pages += 1
        _, data = client.request("GET", next_url)
        items = data.get("data") or []
        for item in items:
            builds_scanned += 1
            attrs = item.get("attributes") or {}
            ver = str(attrs.get("version") or "").strip()
            if ver.isdigit():
                val = int(ver)
                if val > max_asc_build:
                    max_asc_build = val
        links = data.get("links") or {}
        next_link = links.get("next")
        next_url = str(next_link) if isinstance(next_link, str) and next_link.strip() else None

    next_build = max(max_asc_build, int(min_build)) + 1
    return {
        "next_build_number": next_build,
        "max_asc_build": max_asc_build,
        "min_build": int(min_build),
        "builds_scanned": builds_scanned,
        "pages_scanned": pages,
        "dry_run": False,
    }


def poll_build_until_valid(
    client: AscClient,
    app_id: str,
    build_number: str,
    version: Optional[str] = None,
    poll_interval: float = 20.0,
    timeout: float = 1800.0,
    sleep_fn: SleepFn = time.sleep,
    time_fn: TimeFn = time.time,
) -> Dict[str, Any]:
    """Poll GET /v1/builds until target build reaches processingState == VALID."""
    params = [
        ("filter[app]", app_id),
        ("filter[version]", str(build_number)),
        ("limit", "5"),
    ]
    if version:
        params.append(("filter[preReleaseVersion.version]", version))
    query = urllib.parse.urlencode(params)
    path = f"/v1/builds?{query}"

    deadline = time_fn() + max(0.0, timeout)
    last_state = "NOT_FOUND"

    while True:
        _, resp = client.request("GET", path)
        builds = resp.get("data") or []
        if builds:
            build = builds[0]
            attrs = build.get("attributes") or {}
            state = str(attrs.get("processingState") or "UNKNOWN").upper()
            last_state = state
            if state == "VALID":
                return build
            if state in ("INVALID", "FAILED"):
                raise RuntimeError(
                    f"Build {build_number} (id={build.get('id')}) failed App Store Connect processing "
                    f"with processingState={state}"
                )

        if time_fn() >= deadline:
            raise TimeoutError(
                f"Timed out after {timeout:.0f}s waiting for build {build_number} to become VALID "
                f"(last state: {last_state})"
            )
        sleep_fn(poll_interval)


def ensure_export_compliance(client: AscClient, build: Dict[str, Any]) -> bool:
    """Set usesNonExemptEncryption=false on build if not already set. Returns True if patched."""
    build_id = str(build["id"])
    attrs = build.get("attributes") or {}
    if attrs.get("usesNonExemptEncryption") is False:
        return False
    client.request(
        "PATCH",
        f"/v1/builds/{urllib.parse.quote(build_id)}",
        payload={
            "data": {
                "id": build_id,
                "type": "builds",
                "attributes": {"usesNonExemptEncryption": False},
            }
        },
    )
    return True


def update_beta_localizations(
    client: AscClient,
    build_id: str,
    notes_by_locale: Dict[str, str],
) -> Dict[str, str]:
    """Create or patch betaBuildLocalizations for each provided locale (enforcing <= 4000 chars)."""
    if not notes_by_locale:
        return {}
    _, existing_resp = client.request(
        "GET",
        f"/v1/builds/{urllib.parse.quote(build_id)}/betaBuildLocalizations?limit=50",
    )
    existing_by_locale: Dict[str, str] = {}
    for item in existing_resp.get("data") or []:
        loc = (item.get("attributes") or {}).get("locale")
        loc_id = item.get("id")
        if isinstance(loc, str) and isinstance(loc_id, str):
            existing_by_locale[loc] = loc_id

    actions: Dict[str, str] = {}
    for locale, raw_text in notes_by_locale.items():
        if not raw_text or not raw_text.strip():
            continue
        capped = truncate_whats_new(raw_text, max_chars=APPLE_WHATS_NEW_MAX_CHARS)
        if locale in existing_by_locale:
            loc_id = existing_by_locale[locale]
            client.request(
                "PATCH",
                f"/v1/betaBuildLocalizations/{urllib.parse.quote(loc_id)}",
                payload={
                    "data": {
                        "id": loc_id,
                        "type": "betaBuildLocalizations",
                        "attributes": {"whatsNew": capped},
                    }
                },
            )
            actions[locale] = "patched"
        else:
            client.request(
                "POST",
                "/v1/betaBuildLocalizations",
                payload={
                    "data": {
                        "type": "betaBuildLocalizations",
                        "attributes": {"locale": locale, "whatsNew": capped},
                        "relationships": {
                            "build": {"data": {"id": build_id, "type": "builds"}}
                        },
                    }
                },
            )
            actions[locale] = "created"
    return actions


def resolve_beta_group(
    client: AscClient,
    app_id: str,
    group_name: Optional[str] = None,
    group_id: Optional[str] = None,
) -> Tuple[str, str, bool, Optional[bool]]:
    """Resolve (group_id, group_name, is_internal_group, has_access_to_all_builds) for target Beta Group."""
    if group_id and group_id.strip():
        gid = group_id.strip()
        _, resp = client.request("GET", f"/v1/betaGroups/{urllib.parse.quote(gid)}")
        attributes = (resp.get("data") or {}).get("attributes") or {}
        is_internal = bool(attributes.get("isInternalGroup"))
        raw_all_builds = attributes.get("hasAccessToAllBuilds")
        has_access_to_all_builds = raw_all_builds if isinstance(raw_all_builds, bool) else None
        resolved_name = (
            group_name.strip()
            if (group_name and group_name.strip())
            else str(attributes.get("name") or gid)
        )
        return gid, resolved_name, is_internal, has_access_to_all_builds
    if not group_name or not group_name.strip():
        raise ValueError("Either --group-name or --group-id is required")

    target = group_name.strip()
    target_lower = target.lower()
    groups: List[Tuple[str, str, bool, Optional[bool]]] = []
    next_url: Optional[str] = f"/v1/apps/{urllib.parse.quote(app_id)}/betaGroups?limit=200"
    pages = 0

    while next_url and pages < 10:
        pages += 1
        _, resp = client.request("GET", next_url)
        for item in resp.get("data") or []:
            gid = str(item.get("id") or "")
            attrs = item.get("attributes") or {}
            gname = str(attrs.get("name") or "")
            is_internal = bool(attrs.get("isInternalGroup"))
            raw_all_builds = attrs.get("hasAccessToAllBuilds")
            has_access_to_all_builds = raw_all_builds if isinstance(raw_all_builds, bool) else None
            if gid:
                groups.append((gid, gname, is_internal, has_access_to_all_builds))
        links = resp.get("links") or {}
        next_link = links.get("next")
        next_url = str(next_link) if isinstance(next_link, str) and next_link.strip() else None

    for gid, gname, is_internal, has_access_to_all_builds in groups:
        if gname == target:
            return gid, gname, is_internal, has_access_to_all_builds
    for gid, gname, is_internal, has_access_to_all_builds in groups:
        if gname.strip().lower() == target_lower:
            return gid, gname, is_internal, has_access_to_all_builds

    available = ", ".join(f"{name!r} (id={gid})" for gid, name, _, _ in groups) or "<none>"
    raise LookupError(
        f"TestFlight Beta Group {target!r} not found for app {app_id}. "
        f"Available groups: {available}. "
        "Create the group in App Store Connect -> TestFlight first."
    )


def attach_build_to_beta_group(client: AscClient, group_id: str, build_id: str) -> str:
    """Attach build to Beta Group; on HTTP 409 confirm membership before treating as idempotent."""
    path = f"/v1/betaGroups/{urllib.parse.quote(group_id)}/relationships/builds"
    try:
        client.request(
            "POST",
            path,
            payload={"data": [{"id": build_id, "type": "builds"}]},
        )
        return "linked"
    except AscApiError as exc:
        if exc.status != 409:
            raise
        next_url: Optional[str] = (
            f"/v1/builds/{urllib.parse.quote(build_id)}/relationships/betaGroups?limit=200"
        )
        pages = 0
        while next_url and pages < 10:
            pages += 1
            _, verify_resp = client.request("GET", next_url)
            items = verify_resp.get("data") or []
            if any(
                isinstance(item, dict) and str(item.get("id") or "") == group_id
                for item in items
            ):
                return "already_linked"
            links = verify_resp.get("links") or {}
            next_link = links.get("next")
            next_url = str(next_link) if isinstance(next_link, str) and next_link.strip() else None
        raise


def submit_beta_app_review(client: AscClient, build_id: str) -> str:
    """Submit build to Beta App Review; on HTTP 409 confirm active/approved state or re-raise."""
    active_states = ("WAITING_FOR_REVIEW", "IN_REVIEW", "APPROVED")
    submission_path = f"/v1/builds/{urllib.parse.quote(build_id)}/betaAppReviewSubmission"

    def _get_existing_state() -> Optional[str]:
        status, existing = client.request("GET", submission_path, allow_statuses=(404,))
        if status == 200 and isinstance(existing.get("data"), dict):
            return str((existing["data"].get("attributes") or {}).get("betaReviewState") or "")
        return None

    existing_state = _get_existing_state()
    if existing_state in active_states:
        return f"already_submitted:{existing_state}"

    try:
        _, post_resp = client.request(
            "POST",
            "/v1/betaAppReviewSubmissions",
            payload={
                "data": {
                    "type": "betaAppReviewSubmissions",
                    "relationships": {
                        "build": {"data": {"id": build_id, "type": "builds"}}
                    },
                }
            },
        )
    except AscApiError as exc:
        if exc.status != 409:
            raise
        rechecked_state = _get_existing_state()
        if rechecked_state in active_states:
            return f"already_submitted:{rechecked_state}"
        raise

    state = str(
        ((post_resp.get("data") or {}).get("attributes") or {}).get("betaReviewState")
        or "WAITING_FOR_REVIEW"
    )
    return f"submitted:{state}"


def distribute_build(
    client: AscClient,
    app_id: str,
    build_number: str,
    version: Optional[str],
    notes_by_locale: Dict[str, str],
    group_name: Optional[str] = None,
    group_id: Optional[str] = None,
    submit_beta_review: bool = False,
    poll_interval: float = 20.0,
    timeout: float = 1800.0,
    sleep_fn: SleepFn = time.sleep,
    time_fn: TimeFn = time.time,
) -> Dict[str, Any]:
    build = poll_build_until_valid(
        client=client,
        app_id=app_id,
        build_number=build_number,
        version=version,
        poll_interval=poll_interval,
        timeout=timeout,
        sleep_fn=sleep_fn,
        time_fn=time_fn,
    )
    build_id = str(build["id"])
    compliance_patched = ensure_export_compliance(client, build)
    locale_actions = update_beta_localizations(client, build_id, notes_by_locale)
    resolved_gid, resolved_gname, is_internal_group, has_access_to_all_builds = resolve_beta_group(
        client, app_id=app_id, group_name=group_name, group_id=group_id
    )
    if is_internal_group and has_access_to_all_builds is True:
        # WHY: Apple ASC returns HTTP 422 on POST /relationships/builds for Internal groups with automatic distribution (hasAccessToAllBuilds=true).
        group_link_status = "auto_distributed_internal_group"
    else:
        group_link_status = attach_build_to_beta_group(client, resolved_gid, build_id)
    review_status = "skipped"
    if submit_beta_review:
        review_status = submit_beta_app_review(client, build_id)

    return {
        "dry_run": False,
        "app_id": app_id,
        "build_id": build_id,
        "version": version,
        "build_number": str(build_number),
        "export_compliance": "patched" if compliance_patched else "already_false",
        "localizations": locale_actions,
        "group_id": resolved_gid,
        "group_name": resolved_gname,
        "is_internal_group": is_internal_group,
        "has_access_to_all_builds": has_access_to_all_builds,
        "group_link": group_link_status,
        "beta_review": review_status,
    }


def parse_provisioning_profile_plist(
    plist_bytes: bytes,
    expected_team_id: Optional[str] = None,
) -> Dict[str, str]:
    """Validate decoded .mobileprovision plist and extract uuid, name, team_id, bundle_id."""
    data = plistlib.loads(plist_bytes)
    if not isinstance(data, dict):
        raise ValueError("Decoded provisioning profile plist is not a dictionary.")
    uuid = str(data.get("UUID") or "").strip()
    name = str(data.get("Name") or "").strip()
    if not uuid or not name:
        raise ValueError("Provisioning profile is missing UUID or Name.")
    teams = data.get("TeamIdentifier") or []
    profile_team = str(teams[0]).strip() if isinstance(teams, list) and teams else ""
    if not profile_team:
        raise ValueError("Provisioning profile is missing TeamIdentifier.")
    if expected_team_id is not None:
        want_team = expected_team_id.strip()
        if not want_team or profile_team != want_team:
            raise ValueError(
                f"APPLE_TEAM_ID secret ('{want_team}') does not match "
                f"provisioning profile TeamIdentifier ('{profile_team}')."
            )
    entitlements = data.get("Entitlements") or {}
    app_id = (
        str(entitlements.get("application-identifier") or "").strip()
        if isinstance(entitlements, dict)
        else ""
    )
    prefix = f"{profile_team}."
    if not app_id.startswith(prefix):
        raise ValueError(
            f"Provisioning profile Entitlements.application-identifier ('{app_id}') "
            f"does not start with TeamIdentifier prefix ('{prefix}')."
        )
    bundle_id = app_id[len(prefix) :]
    if not bundle_id or "*" in bundle_id:
        raise ValueError(
            f"Provisioning profile bundle_id ('{bundle_id}') is empty or contains wildcard '*' "
            "(App Store Connect / TestFlight requires an explicit App ID)."
        )
    return {
        "uuid": uuid,
        "name": name,
        "team_id": profile_team,
        "bundle_id": bundle_id,
    }


def _load_notes(
    notes_file: Optional[str],
    whats_new_ru: Optional[str],
    whats_new_en: Optional[str],
) -> Dict[str, str]:
    notes: Dict[str, str] = {}
    if notes_file:
        raw = json.loads(Path(notes_file).read_text(encoding="utf-8"))
        if isinstance(raw, dict):
            for key in ("ru", "en-US"):
                val = raw.get(key)
                if isinstance(val, str) and val.strip():
                    notes[key] = truncate_whats_new(val)
    if whats_new_ru and whats_new_ru.strip():
        notes["ru"] = truncate_whats_new(whats_new_ru)
    if whats_new_en and whats_new_en.strip():
        notes["en-US"] = truncate_whats_new(whats_new_en)
    return notes


def _build_client_from_args(args: argparse.Namespace) -> AscClient:
    key_id = (args.key_id or os.environ.get("ASC_KEY_ID") or "").strip()
    issuer_id = (args.issuer_id or os.environ.get("ASC_ISSUER_ID") or "").strip()
    p8_raw = (args.private_key_path or os.environ.get("ASC_PRIVATE_KEY_PATH") or "").strip()
    if not key_id or not issuer_id or not p8_raw:
        raise ValueError(
            "Missing App Store Connect credentials: require --key-id (ASC_KEY_ID), "
            "--issuer-id (ASC_ISSUER_ID), and --private-key-path (ASC_PRIVATE_KEY_PATH)"
        )
    p8_path = Path(p8_raw)
    return AscClient(
        token_provider=lambda: generate_asc_jwt(key_id=key_id, issuer_id=issuer_id, private_key_path=p8_path)
    )


def _add_common_auth_args(parser: argparse.ArgumentParser) -> None:
    parser.add_argument("--app-id", default=None, help="App Store Connect App ID (or ASC_APP_ID)")
    parser.add_argument("--key-id", default=None, help="ASC API Key ID (or ASC_KEY_ID)")
    parser.add_argument("--issuer-id", default=None, help="ASC API Issuer ID (or ASC_ISSUER_ID)")
    parser.add_argument(
        "--private-key-path",
        default=None,
        help="Path to AuthKey_<ID>.p8 file (or ASC_PRIVATE_KEY_PATH)",
    )
    parser.add_argument("--dry-run", action="store_true", help="Do not call App Store Connect API")


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        description="App Store Connect TestFlight build numbering & distribution CLI"
    )
    sub = parser.add_subparsers(dest="command", required=True)

    p_next = sub.add_parser("next-build-number", help="Compute next monotonic CFBundleVersion")
    _add_common_auth_args(p_next)
    p_next.add_argument("--min-build", type=int, default=2, help="Floor build number before +1 (default: 2)")
    p_next.add_argument("--json", action="store_true", help="Output structured JSON instead of bare integer")

    p_dist = sub.add_parser("distribute", help="Wait for VALID build, set compliance/notes, attach group")
    _add_common_auth_args(p_dist)
    p_dist.add_argument("--version", default=None, help="CFBundleShortVersionString (e.g. 1.0.0)")
    p_dist.add_argument("--build-number", required=True, help="CFBundleVersion (e.g. 42)")
    p_dist.add_argument("--notes-file", default=None, help="JSON file from generate-testflight-notes.py")
    p_dist.add_argument("--whats-new-ru", default=None, help="Explicit Russian What to Test text")
    p_dist.add_argument("--whats-new-en", default=None, help="Explicit English (en-US) What to Test text")
    p_dist.add_argument("--group-name", default=None, help="Target Beta Group name (e.g. Internal)")
    p_dist.add_argument("--group-id", default=None, help="Target Beta Group ID (skips name lookup)")
    p_dist.add_argument(
        "--submit-beta-review",
        action="store_true",
        help="Submit build for Apple Beta App Review (for External Beta / Release Candidate)",
    )
    p_dist.add_argument("--poll-interval", type=float, default=20.0, help="Polling interval in seconds")
    p_dist.add_argument("--timeout", type=float, default=1800.0, help="Max wait seconds for VALID state")
    p_dist.add_argument("--output", default=None, help="Optional JSON report path")

    p_prof = sub.add_parser(
        "parse-profile",
        help="Decode and validate a .mobileprovision file and extract uuid, name, and explicit bundle_id",
    )
    p_prof.add_argument("--profile", required=True, help="Path to .mobileprovision file")
    p_prof.add_argument(
        "--expected-team-id",
        default=None,
        help="Optional Apple Team ID that must match TeamIdentifier in the profile",
    )
    p_prof.add_argument("--json", action="store_true", help="Output structured JSON instead of TSV")

    args = parser.parse_args(argv)
    if args.command == "parse-profile":
        proc = subprocess.run(
            ["security", "cms", "-D", "-i", args.profile],
            capture_output=True,
            check=False,
        )
        if proc.returncode != 0:
            err = proc.stderr.decode("utf-8", errors="replace").strip()
            sys.stderr.write(f"::error::security cms -D failed for provisioning profile: {err}\n")
            return 1
        try:
            meta = parse_provisioning_profile_plist(
                proc.stdout, expected_team_id=args.expected_team_id
            )
        except ValueError as exc:
            sys.stderr.write(f"::error::{exc}\n")
            return 1
        if args.json:
            sys.stdout.write(json.dumps(meta, ensure_ascii=False, indent=2) + "\n")
        else:
            sys.stdout.write(f"{meta['uuid']}\t{meta['name']}\t{meta['bundle_id']}\n")
        return 0

    app_id = (args.app_id or os.environ.get("ASC_APP_ID") or "").strip()

    if args.command == "next-build-number":
        if args.dry_run:
            result = {
                "next_build_number": int(args.min_build) + 1,
                "max_asc_build": 0,
                "min_build": int(args.min_build),
                "builds_scanned": 0,
                "pages_scanned": 0,
                "dry_run": True,
            }
        else:
            if not app_id:
                sys.stderr.write("error: --app-id (or ASC_APP_ID) is required\n")
                return 2
            client = _build_client_from_args(args)
            result = compute_next_build_number(client, app_id=app_id, min_build=args.min_build)
        if args.json:
            sys.stdout.write(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
        else:
            sys.stdout.write(f"{result['next_build_number']}\n")
        return 0

    if args.command == "distribute":
        notes = _load_notes(args.notes_file, args.whats_new_ru, args.whats_new_en)
        if not args.group_name and not args.group_id:
            sys.stderr.write("error: either --group-name or --group-id is required\n")
            return 2
        if args.dry_run:
            report: Dict[str, Any] = {
                "dry_run": True,
                "app_id": app_id or "<dry-run>",
                "version": args.version,
                "build_number": str(args.build_number),
                "group_name": args.group_name,
                "group_id": args.group_id,
                "submit_beta_review": bool(args.submit_beta_review),
                "locales_prepared": {k: len(v) for k, v in notes.items()},
                "planned_steps": [
                    "poll GET /v1/builds until processingState == VALID",
                    "PATCH /v1/builds/{id} usesNonExemptEncryption=false",
                    "GET/POST/PATCH /v1/betaBuildLocalizations (ru, en-US)",
                    "resolve Beta Group and POST /v1/betaGroups/{groupId}/relationships/builds",
                ]
                + (["POST /v1/betaAppReviewSubmissions"] if args.submit_beta_review else []),
            }
        else:
            if not app_id:
                sys.stderr.write("error: --app-id (or ASC_APP_ID) is required\n")
                return 2
            client = _build_client_from_args(args)
            report = distribute_build(
                client=client,
                app_id=app_id,
                build_number=str(args.build_number),
                version=args.version,
                notes_by_locale=notes,
                group_name=args.group_name,
                group_id=args.group_id,
                submit_beta_review=bool(args.submit_beta_review),
                poll_interval=args.poll_interval,
                timeout=args.timeout,
            )

        rendered = json.dumps(report, ensure_ascii=False, indent=2) + "\n"
        if args.output:
            out_path = Path(args.output)
            out_path.parent.mkdir(parents=True, exist_ok=True)
            out_path.write_text(rendered, encoding="utf-8")
        sys.stdout.write(rendered)
        return 0

    return 2


if __name__ == "__main__":
    raise SystemExit(main())
