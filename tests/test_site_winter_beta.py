import pathlib
import re
import unittest

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
SITE_DIR = REPO_ROOT / "site"
STORE_READINESS = REPO_ROOT / "docs" / "product" / "gtm" / "store-readiness-v1.md"

HTML_FILES = [
    SITE_DIR / "index.html",
    SITE_DIR / "privacy" / "index.html",
    SITE_DIR / "terms" / "index.html",
    SITE_DIR / "404.html",
]

LIVE_SITE_ORIGIN = "https://traverse-bike.pages.dev"
LIVE_SUPPORT_URL = "https://github.com/iiiivaska/TraVerse/issues"


def _hex_to_rgb(hex_color: str) -> tuple[int, int, int]:
    h = hex_color.lstrip("#")
    return int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16)


def _relative_luminance(hex_color: str) -> float:
    def channel(c: int) -> float:
        s = c / 255.0
        return s / 12.92 if s <= 0.03928 else ((s + 0.055) / 1.055) ** 2.4

    r, g, b = _hex_to_rgb(hex_color)
    return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b)


def _contrast_ratio(fg: str, bg: str) -> float:
    l1 = _relative_luminance(fg)
    l2 = _relative_luminance(bg)
    lighter, darker = max(l1, l2), min(l1, l2)
    return (lighter + 0.05) / (darker + 0.05)


class TestSiteWinterBetaAndDesignV11(unittest.TestCase):
    def test_zero_dead_support_email_across_site_and_store_readiness(self) -> None:
        for path in [*HTML_FILES, STORE_READINESS]:
            text = path.read_text(encoding="utf-8")
            self.assertNotIn(
                "support@traverse.bike",
                text,
                f"Dead NXDOMAIN email support@traverse.bike still present in {path.relative_to(REPO_ROOT)}",
            )

    def test_zero_dead_traverse_bike_urls_in_site(self) -> None:
        for path in HTML_FILES:
            text = path.read_text(encoding="utf-8")
            self.assertNotRegex(
                text,
                r"https?://traverse\.bike\b",
                f"Dead https://traverse.bike URL found in {path.relative_to(REPO_ROOT)}",
            )
            self.assertNotIn(
                "on traverse.bike",
                text,
                f"Stale domain text found in {path.relative_to(REPO_ROOT)}",
            )
            self.assertNotIn(
                "на traverse.bike",
                text,
                f"Stale Russian domain text found in {path.relative_to(REPO_ROOT)}",
            )

    def test_live_pages_dev_and_github_support_links_present(self) -> None:
        for path in HTML_FILES:
            text = path.read_text(encoding="utf-8")
            self.assertIn(
                LIVE_SUPPORT_URL,
                text,
                f"Missing live GitHub Issues support URL in {path.relative_to(REPO_ROOT)}",
            )

        index_html = (SITE_DIR / "index.html").read_text(encoding="utf-8")
        privacy_html = (SITE_DIR / "privacy" / "index.html").read_text(encoding="utf-8")
        terms_html = (SITE_DIR / "terms" / "index.html").read_text(encoding="utf-8")

        self.assertIn(f'<link rel="canonical" href="{LIVE_SITE_ORIGIN}/">', index_html)
        self.assertIn(f'<meta property="og:url" content="{LIVE_SITE_ORIGIN}/">', index_html)
        self.assertIn(f'<link rel="canonical" href="{LIVE_SITE_ORIGIN}/privacy">', privacy_html)
        self.assertIn(f'<link rel="canonical" href="{LIVE_SITE_ORIGIN}/terms">', terms_html)
        self.assertIn(f"{LIVE_SITE_ORIGIN}/privacy", privacy_html)
        self.assertIn(f"{LIVE_SITE_ORIGIN}/terms", terms_html)
        self.assertIn("Поддержка и баг-репорты (GitHub Issues)", index_html)
        self.assertIn("Support &amp; Issue Tracker (GitHub)", index_html)

    def test_store_readiness_uses_live_pages_dev_and_github_support(self) -> None:
        text = STORE_READINESS.read_text(encoding="utf-8")
        self.assertIn(f"{LIVE_SITE_ORIGIN}/privacy", text)
        self.assertIn(f"{LIVE_SITE_ORIGIN}/terms", text)
        self.assertIn(LIVE_SUPPORT_URL, text)

        # No unanchored dead https://traverse.bike URLs in active sections or copy-paste blocks.
        for lineno, line in enumerate(text.splitlines(), start=1):
            if "https://traverse.bike" in line:
                self.assertRegex(
                    line.lower(),
                    r"(будущ|future|после покупки|custom domain|кастомн)",
                    f"Unanchored dead https://traverse.bike at store-readiness-v1.md:{lineno}: {line}",
                )

        # Verify App Review Notes blocks §4.1 and §4.2 use pages.dev exclusively.
        review_section = text.split("## 4.", 1)[1]
        self.assertNotIn("https://traverse.bike", review_section)
        self.assertIn(f"Privacy Policy: {LIVE_SITE_ORIGIN}/privacy", review_section)
        self.assertIn(f"Terms of Use (EULA): {LIVE_SITE_ORIGIN}/terms", review_section)
        self.assertIn(LIVE_SUPPORT_URL, review_section)

    def test_152fz_clean_and_strict_csp_preserved(self) -> None:
        headers = (SITE_DIR / "_headers").read_text(encoding="utf-8")
        self.assertIn("default-src 'none'", headers)
        self.assertIn("form-action 'none'", headers)
        self.assertIn("frame-ancestors 'none'", headers)

        for path in HTML_FILES:
            text = path.read_text(encoding="utf-8")
            self.assertNotRegex(text, r"<form\b", f"Form found in {path.name}")
            self.assertNotRegex(text, r"<input\b", f"Input found in {path.name}")
            self.assertNotRegex(text, r"<iframe\b", f"Iframe found in {path.name}")
            # Only local /site.js script allowed.
            scripts = re.findall(r"<script[^>]+src=[\"']([^\"']+)[\"']", text)
            self.assertEqual(scripts, ["/site.js"], f"Unexpected script tags in {path.name}: {scripts}")

        site_js = (SITE_DIR / "site.js").read_text(encoding="utf-8")
        self.assertNotIn("fetch(", site_js)
        self.assertNotIn("XMLHttpRequest", site_js)
        self.assertNotIn("document.cookie", site_js)

    def test_free_winter_beta_copy_and_no_active_checkout_pitch(self) -> None:
        index_html = (SITE_DIR / "index.html").read_text(encoding="utf-8")
        self.assertIn("Join Free Winter Beta", index_html)
        self.assertIn("Присоединиться к Зимней Бете", index_html)
        self.assertNotIn("Explore v1.0.0", index_html)
        self.assertNotIn("Возможности v1.0.0", index_html)
        self.assertIn('id="beta"', index_html)
        self.assertIn("TestFlight", index_html)
        self.assertIn("Google Play Closed Testing", index_html)
        self.assertIn("Dec 2026", index_html)
        self.assertIn("Feb 2027", index_html)
        self.assertIn("Spring 2027", index_html)
        # Do not pitch active $29.99/yr or $79.99 Lifetime checkout in #pricing.
        pricing_match = re.search(r'<section id="pricing".*?</section>', index_html, re.DOTALL)
        self.assertIsNotNone(pricing_match, "Missing #pricing section")
        pricing_html = pricing_match.group(0)
        self.assertNotIn("$29.99/yr", pricing_html)
        self.assertNotIn("$79.99", pricing_html)
        self.assertIn("$0", pricing_html)

    def test_design_v11_topo_paper_and_amber_tokens_and_frontier_only_svg(self) -> None:
        css = (SITE_DIR / "styles.css").read_text(encoding="utf-8")
        # Day theme tokens
        for token_hex in ("#F3EFE6", "#C6E2BE", "#8FC4EE", "#147D3F", "#D98B00"):
            self.assertIn(token_hex, css, f"Missing Design v1.1 Day color {token_hex} in styles.css")
        # Parchment fog (#DFD9CC -> rgb 223, 217, 204)
        self.assertTrue(
            "#DFD9CC" in css or "223, 217, 204" in css,
            "Missing parchment fog #DFD9CC in styles.css",
        )
        # Dark theme tokens
        for token_hex in ("#121821", "#173328", "#102C49", "#34D399", "#FFB81C"):
            self.assertIn(token_hex, css, f"Missing Design v1.1 Dark color {token_hex} in styles.css")
        # Night fog (#090D14 -> rgb 9, 13, 20)
        self.assertTrue(
            "#090D14" in css or "9, 13, 20" in css,
            "Missing night fog #090D14 in styles.css",
        )

        # Frontier-only H3 hero SVG (ZERO inner hex grid!)
        index_html = (SITE_DIR / "index.html").read_text(encoding="utf-8")
        self.assertNotIn("svg-hex-unlocked", index_html)
        self.assertNotIn("svg-hex-fog", index_html)
        self.assertIn("svg-frontier-stroke", index_html)
        self.assertIn("svg-frontier-halo", index_html)

    def test_wcag_aa_contrast_of_v11_palette_pairs(self) -> None:
        # Day theme text/button contrast checks
        self.assertGreaterEqual(_contrast_ratio("#111317", "#F3EFE6"), 12.0)
        self.assertGreaterEqual(_contrast_ratio("#3E4552", "#F3EFE6"), 7.0)
        self.assertGreaterEqual(_contrast_ratio("#545C6B", "#F3EFE6"), 4.5)
        self.assertGreaterEqual(_contrast_ratio("#116A35", "#F3EFE6"), 4.5)
        self.assertGreaterEqual(_contrast_ratio("#0A0C0F", "#FFB81C"), 10.0)
        self.assertGreaterEqual(_contrast_ratio("#0A0C0F", "#D98B00"), 7.0)

        # Dark theme text/button contrast checks
        self.assertGreaterEqual(_contrast_ratio("#F8FAFC", "#121821"), 14.0)
        self.assertGreaterEqual(_contrast_ratio("#B6C2D4", "#121821"), 8.0)
        self.assertGreaterEqual(_contrast_ratio("#8E9DB5", "#121821"), 5.5)
        self.assertGreaterEqual(_contrast_ratio("#FFB81C", "#121821"), 9.0)
        self.assertGreaterEqual(_contrast_ratio("#34D399", "#121821"), 8.5)


if __name__ == "__main__":
    unittest.main()
