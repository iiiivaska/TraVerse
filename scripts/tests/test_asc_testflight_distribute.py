#!/usr/bin/env python3
"""Unit tests for scripts/asc-testflight-distribute.py."""

from __future__ import annotations

import importlib.util
import io
import json
import plistlib
import subprocess
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

REPO_ROOT = Path(__file__).resolve().parents[2]
SCRIPT_PATH = REPO_ROOT / "scripts" / "asc-testflight-distribute.py"

_SPEC = importlib.util.spec_from_file_location("asc_testflight_distribute", SCRIPT_PATH)
assert _SPEC and _SPEC.loader
mod = importlib.util.module_from_spec(_SPEC)
sys.modules[_SPEC.name] = mod
_SPEC.loader.exec_module(mod)


def _der_seq(r_int_bytes: bytes, s_int_bytes: bytes) -> bytes:
    r_part = b"\x02" + bytes([len(r_int_bytes)]) + r_int_bytes
    s_part = b"\x02" + bytes([len(s_int_bytes)]) + s_int_bytes
    body = r_part + s_part
    return b"\x30" + bytes([len(body)]) + body


class DerAndJwtTests(unittest.TestCase):
    def test_der_to_p1363_handles_31_32_and_33_byte_coordinates(self) -> None:
        # 33-byte R (leading 0x00 because MSB=0x81) + 31-byte S (needs left 0x00 pad)
        r_33 = b"\x00\x81" + bytes(range(1, 32))
        s_31 = bytes(range(1, 32))
        der = _der_seq(r_33, s_31)
        raw = mod.der_ecdsa_to_p1363(der, coord_size=32)
        self.assertEqual(len(raw), 64)
        self.assertEqual(raw[:32], r_33[1:])
        self.assertEqual(raw[32:], b"\x00" + s_31)

        # 30-byte R + 32-byte S
        r_30 = b"\x7f" + (b"\xaa" * 29)
        s_32 = b"\x12" * 32
        raw2 = mod.der_ecdsa_to_p1363(_der_seq(r_30, s_32), coord_size=32)
        self.assertEqual(len(raw2), 64)
        self.assertEqual(raw2[:32], b"\x00\x00" + r_30)
        self.assertEqual(raw2[32:], s_32)

        # Round-trip back to DER and back to P1363
        round_tripped = mod.der_ecdsa_to_p1363(mod.p1363_to_der_ecdsa(raw, 32), 32)
        self.assertEqual(round_tripped, raw)

    def test_der_to_p1363_rejects_malformed_inputs(self) -> None:
        # Negative DER integer (high bit set without leading 0x00)
        bad_neg = _der_seq(b"\x80" + b"\x01" * 31, b"\x01" * 32)
        with self.assertRaises(ValueError):
            mod.der_ecdsa_to_p1363(bad_neg)

        # Coordinate too wide (33 non-zero bytes)
        bad_wide = _der_seq(b"\x01" * 33, b"\x01" * 32)
        with self.assertRaises(ValueError):
            mod.der_ecdsa_to_p1363(bad_wide)

        # Truncated sequence
        with self.assertRaises(ValueError):
            mod.der_ecdsa_to_p1363(b"\x30\x10\x02\x01\x01")

    def test_real_openssl_prime256v1_es256_jwt_roundtrip_verification(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            ec_key = tmp_path / "ec_raw.pem"
            p8_key = tmp_path / "AuthKey_TEST123456.p8"
            pub_key = tmp_path / "pub.pem"

            # Generate ephemeral prime256v1 key in PKCS#8 (.p8 format Apple issues)
            subprocess.run(
                ["openssl", "ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", str(ec_key)],
                check=True,
                capture_output=True,
            )
            subprocess.run(
                ["openssl", "pkcs8", "-topk8", "-nocrypt", "-in", str(ec_key), "-out", str(p8_key)],
                check=True,
                capture_output=True,
            )
            subprocess.run(
                ["openssl", "ec", "-in", str(p8_key), "-pubout", "-out", str(pub_key)],
                check=True,
                capture_output=True,
            )

            # Sign 5 tokens (different timestamps -> distinct k nonces & DER lengths) and cryptographically verify each.
            for idx in range(5):
                token = mod.generate_asc_jwt(
                    key_id="KEY1234567",
                    issuer_id="11111111-2222-3333-4444-555555555555",
                    private_key_path=p8_key,
                    now_ts=1760000000 + idx,
                    lifetime_sec=900,
                )
                parts = token.split(".")
                self.assertEqual(len(parts), 3)

                header = json.loads(mod.b64url_decode(parts[0]).decode("utf-8"))
                payload = json.loads(mod.b64url_decode(parts[1]).decode("utf-8"))
                raw_sig = mod.b64url_decode(parts[2])

                self.assertEqual(header, {"alg": "ES256", "kid": "KEY1234567", "typ": "JWT"})
                self.assertEqual(payload["iss"], "11111111-2222-3333-4444-555555555555")
                self.assertEqual(payload["aud"], "appstoreconnect-v1")
                self.assertEqual(payload["exp"] - payload["iat"], 900)
                self.assertEqual(len(raw_sig), 64)

                # Convert IEEE P1363 64-byte signature back to DER and verify with OpenSSL public key.
                der_sig_path = tmp_path / f"sig_{idx}.der"
                der_sig_path.write_bytes(mod.p1363_to_der_ecdsa(raw_sig, coord_size=32))
                signing_input = f"{parts[0]}.{parts[1]}".encode("ascii")
                verify = subprocess.run(
                    ["openssl", "dgst", "-sha256", "-verify", str(pub_key), "-signature", str(der_sig_path)],
                    input=signing_input,
                    capture_output=True,
                    check=False,
                )
                self.assertEqual(
                    verify.returncode,
                    0,
                    f"OpenSSL verification failed on iteration {idx}: {verify.stderr.decode('utf-8', 'replace')}",
                )


class AscWorkflowTests(unittest.TestCase):
    def _make_client(
        self,
        handler: Any,
        now_box: Optional[List[float]] = None,
        token_calls: Optional[List[int]] = None,
    ) -> Tuple[Any, List[float]]:
        clock = now_box if now_box is not None else [1000.0]
        sleeps: List[float] = []

        def fake_time() -> float:
            return clock[0]

        def fake_sleep(sec: float) -> None:
            sleeps.append(sec)
            clock[0] += sec

        def fake_token() -> str:
            if token_calls is not None:
                token_calls.append(len(token_calls) + 1)
            return "test_jwt_placeholder"

        client = mod.AscClient(
            token_provider=fake_token,
            http_fn=handler,
            sleep_fn=fake_sleep,
            time_fn=fake_time,
        )
        return client, sleeps

    def test_next_build_number_handles_empty_non_numeric_pagination_and_floor(self) -> None:
        # 1. Empty builds -> min_build + 1
        client_empty, _ = self._make_client(lambda m, u, h, b, t: (200, json.dumps({"data": []})))
        res_empty = mod.compute_next_build_number(client_empty, app_id="123456", min_build=2)
        self.assertEqual(res_empty["next_build_number"], 3)
        self.assertEqual(res_empty["max_asc_build"], 0)

        # 2. Paginated builds with non-numeric versions and "9" vs "10" vs "42"
        def paginated_handler(
            method: str, url: str, headers: Dict[str, str], body: Optional[bytes], timeout: float
        ) -> Tuple[int, str]:
            if "page=2" in url:
                return 200, json.dumps(
                    {
                        "data": [
                            {"id": "b4", "attributes": {"version": "42"}},
                            {"id": "b5", "attributes": {"version": "1.0.99"}},
                        ]
                    }
                )
            return 200, json.dumps(
                {
                    "data": [
                        {"id": "b1", "attributes": {"version": "9"}},
                        {"id": "b2", "attributes": {"version": "10"}},
                        {"id": "b3", "attributes": {"version": "beta-rc"}},
                    ],
                    "links": {"next": "https://api.appstoreconnect.apple.com/v1/builds?page=2"},
                }
            )

        client_pages, _ = self._make_client(paginated_handler)
        res_pages = mod.compute_next_build_number(client_pages, app_id="123456", min_build=5)
        self.assertEqual(res_pages["next_build_number"], 43)
        self.assertEqual(res_pages["max_asc_build"], 42)
        self.assertEqual(res_pages["builds_scanned"], 5)
        self.assertEqual(res_pages["pages_scanned"], 2)

        # 3. Floor overrides smaller ASC build
        res_floor = mod.compute_next_build_number(client_pages, app_id="123456", min_build=100)
        self.assertEqual(res_floor["next_build_number"], 101)

    def test_distribute_full_flow_polling_compliance_notes_group_and_review(self) -> None:
        calls: List[Tuple[str, str, Optional[Dict[str, Any]]]] = []
        poll_count = [0]

        def handler(
            method: str, url: str, headers: Dict[str, str], body: Optional[bytes], timeout: float
        ) -> Tuple[int, str]:
            parsed_body = json.loads(body.decode("utf-8")) if body else None
            calls.append((method, url, parsed_body))

            if method == "GET" and "/v1/builds?" in url:
                poll_count[0] += 1
                if poll_count[0] == 1:
                    return 200, json.dumps({"data": []})
                if poll_count[0] == 2:
                    return 200, json.dumps(
                        {"data": [{"id": "build-77", "attributes": {"processingState": "PROCESSING"}}]}
                    )
                return 200, json.dumps(
                    {
                        "data": [
                            {
                                "id": "build-77",
                                "attributes": {
                                    "processingState": "VALID",
                                    "usesNonExemptEncryption": None,
                                },
                            }
                        ]
                    }
                )

            if method == "PATCH" and url.endswith("/v1/builds/build-77"):
                return 200, json.dumps({"data": {"id": "build-77"}})

            if method == "GET" and "/v1/builds/build-77/betaBuildLocalizations" in url:
                return 200, json.dumps(
                    {
                        "data": [
                            {"id": "loc-en", "attributes": {"locale": "en-US", "whatsNew": "old"}},
                        ]
                    }
                )

            if method == "PATCH" and url.endswith("/v1/betaBuildLocalizations/loc-en"):
                return 200, json.dumps({"data": {"id": "loc-en"}})

            if method == "POST" and url.endswith("/v1/betaBuildLocalizations"):
                return 201, json.dumps({"data": {"id": "loc-ru"}})

            if method == "GET" and "/v1/apps/999/betaGroups" in url:
                return 200, json.dumps(
                    {
                        "data": [
                            {"id": "grp-int", "attributes": {"name": "Internal"}},
                            {"id": "grp-ext", "attributes": {"name": "External Beta"}},
                        ]
                    }
                )

            if method == "POST" and url.endswith("/v1/betaGroups/grp-ext/relationships/builds"):
                return 204, ""

            if method == "GET" and url.endswith("/v1/builds/build-77/betaAppReviewSubmission"):
                return 404, json.dumps({"errors": [{"code": "NOT_FOUND"}]})

            if method == "POST" and url.endswith("/v1/betaAppReviewSubmissions"):
                return 201, json.dumps(
                    {"data": {"id": "rev-1", "attributes": {"betaReviewState": "WAITING_FOR_REVIEW"}}}
                )

            raise AssertionError(f"Unexpected HTTP call: {method} {url}")

        clock = [1000.0]
        token_calls: List[int] = []
        client, sleeps = self._make_client(handler, now_box=clock, token_calls=token_calls)

        oversized_ru = "Очень длинный текст проверки. " * 200
        report = mod.distribute_build(
            client=client,
            app_id="999",
            build_number="77",
            version="1.0.0",
            notes_by_locale={"ru": oversized_ru, "en-US": "Check offline Fog of War"},
            group_name="external beta",  # case-insensitive match
            submit_beta_review=True,
            poll_interval=350.0,  # 2 sleeps = 700s -> triggers JWT auto-refresh!
            timeout=2000.0,
            sleep_fn=lambda s: (sleeps.append(s), clock.__setitem__(0, clock[0] + s)),
            time_fn=lambda: clock[0],
        )

        self.assertEqual(report["build_id"], "build-77")
        self.assertEqual(report["export_compliance"], "patched")
        self.assertEqual(report["localizations"], {"ru": "created", "en-US": "patched"})
        self.assertEqual(report["group_id"], "grp-ext")
        self.assertIs(report["is_internal_group"], False)
        self.assertEqual(report["group_link"], "linked")
        self.assertEqual(report["beta_review"], "submitted:WAITING_FOR_REVIEW")
        self.assertEqual(len(sleeps), 2)
        self.assertGreaterEqual(len(token_calls), 2, "Expected JWT refresh after >600s polling")

        # Verify capped <= 4000 chars was sent to Apple API for 'ru'
        ru_post = [b for m, u, b in calls if m == "POST" and u.endswith("/v1/betaBuildLocalizations")][0]
        assert ru_post is not None
        self.assertLessEqual(len(ru_post["data"]["attributes"]["whatsNew"]), 4000)

        # Verify Export Compliance payload
        comp_patch = [b for m, u, b in calls if m == "PATCH" and u.endswith("/v1/builds/build-77")][0]
        assert comp_patch is not None
        self.assertIs(comp_patch["data"]["attributes"]["usesNonExemptEncryption"], False)

    def test_distribute_internal_group_by_name_skips_relationship_post(self) -> None:
        calls: List[Tuple[str, str]] = []

        def handler(
            method: str, url: str, headers: Dict[str, str], body: Optional[bytes], timeout: float
        ) -> Tuple[int, str]:
            calls.append((method, url))
            if method == "GET" and "/v1/builds?" in url:
                return 200, json.dumps(
                    {
                        "data": [
                            {
                                "id": "build-88",
                                "attributes": {
                                    "processingState": "VALID",
                                    "usesNonExemptEncryption": None,
                                },
                            }
                        ]
                    }
                )
            if method == "PATCH" and url.endswith("/v1/builds/build-88"):
                return 200, json.dumps({"data": {"id": "build-88"}})
            if method == "GET" and "/v1/builds/build-88/betaBuildLocalizations" in url:
                return 200, json.dumps({"data": []})
            if method == "POST" and url.endswith("/v1/betaBuildLocalizations"):
                return 201, json.dumps({"data": {"id": "loc-new"}})
            if method == "GET" and "/v1/apps/999/betaGroups" in url:
                return 200, json.dumps(
                    {
                        "data": [
                            {
                                "id": "grp-int",
                                "attributes": {
                                    "name": "Internal",
                                    "isInternalGroup": True,
                                    "hasAccessToAllBuilds": True,
                                },
                            },
                            {
                                "id": "grp-ext",
                                "attributes": {
                                    "name": "External Beta",
                                    "isInternalGroup": False,
                                    "hasAccessToAllBuilds": False,
                                },
                            },
                        ]
                    }
                )
            raise AssertionError(f"Unexpected HTTP call: {method} {url}")

        client, _ = self._make_client(handler)
        report = mod.distribute_build(
            client=client,
            app_id="999",
            build_number="88",
            version="1.0.0",
            notes_by_locale={"ru": "Сборка для команды", "en-US": "Internal build"},
            group_name="Internal",
            submit_beta_review=False,
        )

        self.assertEqual(report["export_compliance"], "patched")
        self.assertEqual(report["localizations"], {"ru": "created", "en-US": "created"})
        self.assertEqual(report["group_id"], "grp-int")
        self.assertEqual(report["group_name"], "Internal")
        self.assertIs(report["is_internal_group"], True)
        self.assertIs(report["has_access_to_all_builds"], True)
        self.assertEqual(report["group_link"], "auto_distributed_internal_group")
        post_rel_calls = [
            (m, u) for m, u in calls if m == "POST" and "/relationships/builds" in u
        ]
        self.assertEqual(post_rel_calls, [])

    def test_distribute_internal_group_by_id_fetches_group_and_skips_relationship_post(self) -> None:
        calls: List[Tuple[str, str]] = []

        def handler(
            method: str, url: str, headers: Dict[str, str], body: Optional[bytes], timeout: float
        ) -> Tuple[int, str]:
            calls.append((method, url))
            if method == "GET" and "/v1/builds?" in url:
                return 200, json.dumps(
                    {
                        "data": [
                            {
                                "id": "build-89",
                                "attributes": {
                                    "processingState": "VALID",
                                    "usesNonExemptEncryption": False,
                                },
                            }
                        ]
                    }
                )
            if method == "GET" and "/v1/builds/build-89/betaBuildLocalizations" in url:
                return 200, json.dumps({"data": []})
            if method == "POST" and url.endswith("/v1/betaBuildLocalizations"):
                return 201, json.dumps({"data": {"id": "loc-ru"}})
            if method == "GET" and url.endswith("/v1/betaGroups/grp-int-42"):
                return 200, json.dumps(
                    {
                        "data": {
                            "id": "grp-int-42",
                            "attributes": {
                                "name": "Core Internal",
                                "isInternalGroup": True,
                                "hasAccessToAllBuilds": True,
                            },
                        }
                    }
                )
            raise AssertionError(f"Unexpected HTTP call: {method} {url}")

        client, _ = self._make_client(handler)
        report = mod.distribute_build(
            client=client,
            app_id="999",
            build_number="89",
            version="1.0.0",
            notes_by_locale={"ru": "Проверка по group_id"},
            group_id="grp-int-42",
        )

        self.assertEqual(report["group_id"], "grp-int-42")
        self.assertEqual(report["group_name"], "Core Internal")
        self.assertIs(report["is_internal_group"], True)
        self.assertIs(report["has_access_to_all_builds"], True)
        self.assertEqual(report["group_link"], "auto_distributed_internal_group")
        post_rel_calls = [
            (m, u) for m, u in calls if m == "POST" and "/relationships/builds" in u
        ]
        self.assertEqual(post_rel_calls, [])
        self.assertEqual(
            mod.resolve_beta_group(client, app_id="999", group_name="Override Name", group_id="grp-int-42"),
            ("grp-int-42", "Override Name", True, True),
        )

    def test_distribute_internal_group_without_all_builds_access_posts_relationship(self) -> None:
        for case_name, group_attrs, expected_access in [
            (
                "explicit_false",
                {"name": "Internal Manual", "isInternalGroup": True, "hasAccessToAllBuilds": False},
                False,
            ),
            (
                "missing_flag_fail_closed",
                {"name": "Internal Manual", "isInternalGroup": True},
                None,
            ),
        ]:
            with self.subTest(case=case_name):
                calls: List[Tuple[str, str]] = []

                def handler(
                    method: str,
                    url: str,
                    headers: Dict[str, str],
                    body: Optional[bytes],
                    timeout: float,
                    _attrs: Dict[str, Any] = group_attrs,
                ) -> Tuple[int, str]:
                    calls.append((method, url))
                    if method == "GET" and "/v1/builds?" in url:
                        return 200, json.dumps(
                            {
                                "data": [
                                    {
                                        "id": "build-91",
                                        "attributes": {
                                            "processingState": "VALID",
                                            "usesNonExemptEncryption": False,
                                        },
                                    }
                                ]
                            }
                        )
                    if method == "GET" and "/v1/apps/999/betaGroups" in url:
                        return 200, json.dumps({"data": [{"id": "grp-int-man", "attributes": _attrs}]})
                    if method == "POST" and url.endswith("/v1/betaGroups/grp-int-man/relationships/builds"):
                        return 204, ""
                    raise AssertionError(f"Unexpected HTTP call: {method} {url}")

                client, _ = self._make_client(handler)
                report = mod.distribute_build(
                    client=client,
                    app_id="999",
                    build_number="91",
                    version="1.0.0",
                    notes_by_locale={},
                    group_name="Internal Manual",
                )
                self.assertEqual(report["group_link"], "linked")
                self.assertIs(report["is_internal_group"], True)
                self.assertIs(report["has_access_to_all_builds"], expected_access)
                post_rel_calls = [
                    (m, u)
                    for m, u in calls
                    if m == "POST" and u.endswith("/v1/betaGroups/grp-int-man/relationships/builds")
                ]
                self.assertEqual(len(post_rel_calls), 1)

    def test_distribute_external_group_links_build_for_false_and_missing_flag(self) -> None:
        for case_name, group_attrs in [
            ("explicit_false", {"name": "External Beta", "isInternalGroup": False}),
            ("missing_flag", {"name": "External Beta"}),
        ]:
            with self.subTest(case=case_name):
                calls: List[Tuple[str, str]] = []

                def handler(
                    method: str,
                    url: str,
                    headers: Dict[str, str],
                    body: Optional[bytes],
                    timeout: float,
                    _attrs: Dict[str, Any] = group_attrs,
                ) -> Tuple[int, str]:
                    calls.append((method, url))
                    if method == "GET" and "/v1/builds?" in url:
                        return 200, json.dumps(
                            {
                                "data": [
                                    {
                                        "id": "build-90",
                                        "attributes": {
                                            "processingState": "VALID",
                                            "usesNonExemptEncryption": False,
                                        },
                                    }
                                ]
                            }
                        )
                    if method == "GET" and "/v1/apps/999/betaGroups" in url:
                        return 200, json.dumps({"data": [{"id": "grp-ext", "attributes": _attrs}]})
                    if method == "POST" and url.endswith("/v1/betaGroups/grp-ext/relationships/builds"):
                        return 204, ""
                    raise AssertionError(f"Unexpected HTTP call: {method} {url}")

                client, _ = self._make_client(handler)
                report = mod.distribute_build(
                    client=client,
                    app_id="999",
                    build_number="90",
                    version="1.0.0",
                    notes_by_locale={},
                    group_name="External Beta",
                )
                self.assertEqual(report["group_link"], "linked")
                self.assertIs(report["is_internal_group"], False)
                post_rel_calls = [
                    (m, u)
                    for m, u in calls
                    if m == "POST" and u.endswith("/v1/betaGroups/grp-ext/relationships/builds")
                ]
                self.assertEqual(len(post_rel_calls), 1)

    def test_distribute_fails_fast_on_invalid_build(self) -> None:
        client, _ = self._make_client(
            lambda m, u, h, b, t: (
                200,
                json.dumps({"data": [{"id": "b-bad", "attributes": {"processingState": "INVALID"}}]}),
            )
        )
        with self.assertRaisesRegex(RuntimeError, "processingState=INVALID"):
            mod.poll_build_until_valid(
                client=client, app_id="999", build_number="5", poll_interval=1.0, timeout=10.0
            )

    def test_idempotent_group_409_when_build_present_in_group(self) -> None:
        def handler(
            method: str, url: str, headers: Dict[str, str], body: Optional[bytes], timeout: float
        ) -> Tuple[int, str]:
            if method == "POST" and url.endswith("/v1/betaGroups/grp-1/relationships/builds"):
                return 409, json.dumps({"errors": [{"code": "ENTITY_ERROR.RELATIONSHIP.INVALID", "detail": "already exists"}]})
            if method == "GET" and "/v1/builds/build-1/relationships/betaGroups?limit=200" in url:
                return 200, json.dumps({"data": [{"id": "grp-1", "type": "betaGroups"}]})
            raise AssertionError(f"Unexpected call: {method} {url}")

        client, _ = self._make_client(handler)
        self.assertEqual(mod.attach_build_to_beta_group(client, "grp-1", "build-1"), "already_linked")

    def test_idempotent_group_409_paginates_build_beta_groups_relationship(self) -> None:
        calls: List[str] = []

        def handler(
            method: str, url: str, headers: Dict[str, str], body: Optional[bytes], timeout: float
        ) -> Tuple[int, str]:
            calls.append(f"{method} {url}")
            if method == "POST" and url.endswith("/v1/betaGroups/grp-2/relationships/builds"):
                return 409, json.dumps({"errors": [{"code": "CONFLICT", "detail": "already exists"}]})
            if method == "GET" and url.endswith("/v1/builds/build-9/relationships/betaGroups?limit=200"):
                return 200, json.dumps(
                    {
                        "data": [{"id": "grp-1", "type": "betaGroups"}],
                        "links": {
                            "next": "https://api.appstoreconnect.apple.com/v1/builds/build-9/relationships/betaGroups?cursor=page2"
                        },
                    }
                )
            if method == "GET" and url.endswith("/v1/builds/build-9/relationships/betaGroups?cursor=page2"):
                return 200, json.dumps({"data": [{"id": "grp-2", "type": "betaGroups"}]})
            raise AssertionError(f"Unexpected call: {method} {url}")

        client, _ = self._make_client(handler)
        self.assertEqual(mod.attach_build_to_beta_group(client, "grp-2", "build-9"), "already_linked")
        self.assertEqual(len(calls), 3)

    def test_group_409_raises_when_build_absent_from_group(self) -> None:
        def handler(
            method: str, url: str, headers: Dict[str, str], body: Optional[bytes], timeout: float
        ) -> Tuple[int, str]:
            if method == "POST" and url.endswith("/v1/betaGroups/grp-1/relationships/builds"):
                return 409, json.dumps(
                    {
                        "errors": [
                            {
                                "code": "STATE_ERROR",
                                "detail": "Build is not eligible for external group without export compliance",
                            }
                        ]
                    }
                )
            if method == "GET" and "/v1/builds/build-1/relationships/betaGroups?limit=200" in url:
                return 200, json.dumps(
                    {
                        "data": [{"id": "grp-other", "type": "betaGroups"}],
                        "links": {
                            "next": "https://api.appstoreconnect.apple.com/v1/builds/build-1/relationships/betaGroups?cursor=page2"
                        },
                    }
                )
            if method == "GET" and url.endswith("/v1/builds/build-1/relationships/betaGroups?cursor=page2"):
                return 200, json.dumps({"data": []})
            raise AssertionError(f"Unexpected call: {method} {url}")

        client, _ = self._make_client(handler)
        with self.assertRaises(mod.AscApiError) as ctx:
            mod.attach_build_to_beta_group(client, "grp-1", "build-1")
        self.assertEqual(ctx.exception.status, 409)
        self.assertIn("STATE_ERROR", str(ctx.exception))
        self.assertIn("not eligible", str(ctx.exception))

    def test_beta_review_409_idempotent_only_when_recheck_is_in_review(self) -> None:
        get_calls = [0]

        def handler(
            method: str, url: str, headers: Dict[str, str], body: Optional[bytes], timeout: float
        ) -> Tuple[int, str]:
            if method == "GET" and url.endswith("/v1/builds/build-1/betaAppReviewSubmission"):
                get_calls[0] += 1
                if get_calls[0] == 1:
                    return 404, json.dumps({"errors": [{"code": "NOT_FOUND"}]})
                return 200, json.dumps(
                    {"data": {"id": "rev-race", "attributes": {"betaReviewState": "IN_REVIEW"}}}
                )
            if method == "POST" and url.endswith("/v1/betaAppReviewSubmissions"):
                return 409, json.dumps({"errors": [{"code": "CONFLICT", "detail": "Already in review"}]})
            raise AssertionError(f"Unexpected call: {method} {url}")

        client, _ = self._make_client(handler)
        self.assertEqual(mod.submit_beta_app_review(client, "build-1"), "already_submitted:IN_REVIEW")
        self.assertEqual(get_calls[0], 2)

    def test_beta_review_409_raises_on_rejected_or_missing_test_info(self) -> None:
        for case_name, recheck_resp in [
            (
                "rejected_state",
                (200, json.dumps({"data": {"id": "rev-rej", "attributes": {"betaReviewState": "REJECTED"}}})),
            ),
            (
                "missing_test_information",
                (404, json.dumps({"errors": [{"code": "NOT_FOUND"}]})),
            ),
        ]:
            with self.subTest(case=case_name):
                def handler(
                    method: str,
                    url: str,
                    headers: Dict[str, str],
                    body: Optional[bytes],
                    timeout: float,
                    _resp: Tuple[int, str] = recheck_resp,
                ) -> Tuple[int, str]:
                    if method == "GET" and url.endswith("/v1/builds/build-2/betaAppReviewSubmission"):
                        return _resp
                    if method == "POST" and url.endswith("/v1/betaAppReviewSubmissions"):
                        return 409, json.dumps(
                            {
                                "errors": [
                                    {
                                        "code": "ENTITY_ERROR.ATTRIBUTE.REQUIRED",
                                        "detail": "Beta App Review requires Test Information (contact email)",
                                    }
                                ]
                            }
                        )
                    raise AssertionError(f"Unexpected call: {method} {url}")

                client, _ = self._make_client(handler)
                with self.assertRaises(mod.AscApiError) as ctx:
                    mod.submit_beta_app_review(client, "build-2")
                self.assertEqual(ctx.exception.status, 409)
                self.assertIn("ENTITY_ERROR.ATTRIBUTE.REQUIRED", str(ctx.exception))
                self.assertIn("Test Information", str(ctx.exception))

    def test_missing_beta_group_error_lists_available_groups(self) -> None:
        client, _ = self._make_client(
            lambda m, u, h, b, t: (
                200,
                json.dumps(
                    {
                        "data": [
                            {"id": "g1", "attributes": {"name": "Internal"}},
                            {"id": "g2", "attributes": {"name": "External Beta"}},
                        ]
                    }
                ),
            )
        )
        with self.assertRaises(LookupError) as ctx:
            mod.resolve_beta_group(client, app_id="999", group_name="Release Candidate")
        msg = str(ctx.exception)
        self.assertIn("Release Candidate", msg)
        self.assertIn("Internal", msg)
        self.assertIn("External Beta", msg)

    def test_cli_dry_run_modes(self) -> None:
        buf = io.StringIO()
        with redirect_stdout(buf):
            rc = mod.main(["next-build-number", "--min-build", "10", "--dry-run", "--json"])
        self.assertEqual(rc, 0)
        parsed = json.loads(buf.getvalue())
        self.assertEqual(parsed["next_build_number"], 11)
        self.assertTrue(parsed["dry_run"])

        with tempfile.TemporaryDirectory() as tmp:
            notes_path = Path(tmp) / "notes.json"
            notes_path.write_text(json.dumps({"ru": "Тест", "en-US": "Test"}), encoding="utf-8")
            buf2 = io.StringIO()
            with redirect_stdout(buf2):
                rc2 = mod.main(
                    [
                        "distribute",
                        "--version",
                        "1.0.0",
                        "--build-number",
                        "11",
                        "--group-name",
                        "Release Candidate",
                        "--notes-file",
                        str(notes_path),
                        "--submit-beta-review",
                        "--dry-run",
                    ]
                )
            self.assertEqual(rc2, 0)
            plan = json.loads(buf2.getvalue())
            self.assertTrue(plan["dry_run"])
            self.assertTrue(plan["submit_beta_review"])
            self.assertEqual(plan["locales_prepared"], {"ru": 4, "en-US": 4})


class ProvisioningProfileParserTests(unittest.TestCase):
    def _plist(self, payload: Dict[str, Any]) -> bytes:
        return plistlib.dumps(payload)

    def test_valid_explicit_profile_extracts_uuid_name_team_and_bundle_id(self) -> None:
        raw = self._plist(
            {
                "UUID": "11111111-2222-3333-4444-555555555555",
                "Name": "TraVerse App Store",
                "TeamIdentifier": ["ABC1234567"],
                "Entitlements": {
                    "application-identifier": "ABC1234567.com.iiiivaska.traverse.app",
                },
            }
        )
        meta = mod.parse_provisioning_profile_plist(raw, expected_team_id="ABC1234567")
        self.assertEqual(
            meta,
            {
                "uuid": "11111111-2222-3333-4444-555555555555",
                "name": "TraVerse App Store",
                "team_id": "ABC1234567",
                "bundle_id": "com.iiiivaska.traverse.app",
            },
        )

    def test_missing_or_mismatched_team_identifier_raises(self) -> None:
        missing_team = self._plist(
            {
                "UUID": "u-1",
                "Name": "Profile",
                "TeamIdentifier": [],
                "Entitlements": {"application-identifier": "ABC1234567.com.iiiivaska.traverse.app"},
            }
        )
        with self.assertRaisesRegex(ValueError, "missing TeamIdentifier"):
            mod.parse_provisioning_profile_plist(missing_team, expected_team_id="ABC1234567")

        wrong_team = self._plist(
            {
                "UUID": "u-2",
                "Name": "Profile",
                "TeamIdentifier": ["ZZZZZZZZZZ"],
                "Entitlements": {"application-identifier": "ZZZZZZZZZZ.com.iiiivaska.traverse.app"},
            }
        )
        with self.assertRaisesRegex(ValueError, "does not match"):
            mod.parse_provisioning_profile_plist(wrong_team, expected_team_id="ABC1234567")
        with self.assertRaisesRegex(ValueError, "does not match"):
            mod.parse_provisioning_profile_plist(wrong_team, expected_team_id="")

    def test_bad_application_identifier_prefix_raises(self) -> None:
        bad_prefix = self._plist(
            {
                "UUID": "u-3",
                "Name": "Profile",
                "TeamIdentifier": ["ABC1234567"],
                "Entitlements": {"application-identifier": "OTHER12345.com.iiiivaska.traverse.app"},
            }
        )
        with self.assertRaisesRegex(ValueError, "does not start with TeamIdentifier prefix"):
            mod.parse_provisioning_profile_plist(bad_prefix, expected_team_id="ABC1234567")

    def test_wildcard_or_empty_bundle_id_raises(self) -> None:
        for app_id in ("ABC1234567.com.iiiivaska.*", "ABC1234567.*", "ABC1234567."):
            with self.subTest(app_id=app_id):
                raw = self._plist(
                    {
                        "UUID": "u-4",
                        "Name": "Wildcard",
                        "TeamIdentifier": ["ABC1234567"],
                        "Entitlements": {"application-identifier": app_id},
                    }
                )
                with self.assertRaisesRegex(ValueError, "empty or contains wildcard"):
                    mod.parse_provisioning_profile_plist(raw, expected_team_id="ABC1234567")


if __name__ == "__main__":
    unittest.main()
