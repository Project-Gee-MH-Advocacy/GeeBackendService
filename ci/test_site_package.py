"""Exercise the package boundary with synthetic public pages and no credentials."""
import base64
import json
from pathlib import Path
import stat
import tempfile
import unittest
import warnings
import zipfile
import zlib

import site_package as site


REVISION = "0123456789abcdef"
ROWS = '[{"title":"Guide","note":"Public reference","url":"https://example.invalid/guide"}]'
KB = '<div id="kb-catalogue" hidden>{}</div>mountKnowledgeBase /rights/data-sources'
FRAME = '<!doctype html><html><title>Project Gee</title>{}</html>'


def patient(rows=ROWS):
    catalogue = KB.format(base64.b64encode(zlib.compress(rows.encode())).decode())
    common = ('<style nonce="GEE_NONCE"></style>VISITORS'
              '<script nonce="GEE_NONCE">const data={"version":"' + REVISION + '"}</script>')
    main = FRAME.format(common + "<!--GEE_PAGE-->" * 4 + catalogue)
    return (main + "<!--GEE_ESSAY-->" + FRAME.format(common)).encode()


def founder():
    roles = "".join(f'<input type="radio" name="role" value="{i}">' for i in range(4))
    html = FRAME.format(
        '<link href="/Project-G.svg"><link href="/style.css"><button class="gee-launch"></button>'
        '<form id="auth" method="post" action="/rights">' + roles + '</form>'
        '<script nonce="ENTRY_NONCE"></script><script nonce="BOOK_NONCE"></script>' + KB.format(ROWS)
    )
    return {"index.html": html.encode(), "style.css": b"body{color:navy}",
            "Project-G.svg": b'<svg xmlns="http://www.w3.org/2000/svg"><path d="M0 0"/></svg>'}


class SitePackageTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.answer = self.root / "gee-answer.json"
        self.answer.write_text(json.dumps({"Outputs": {"Revision": {"Value": REVISION}}}))
        self.patient = self.root / "gee-com.html"
        self.patient.write_bytes(patient())
        self.archive(founder().items())

    def archive(self, rows):
        with zipfile.ZipFile(self.root / "public.zip", "w", zipfile.ZIP_DEFLATED) as archive:
            for name, body in rows:
                archive.writestr(name, body)

    def test_scopes_keep_exact_bytes(self):
        for scope in ("both", "patient", "founder", "kb"):
            with self.subTest(scope=scope):
                expected = {} if scope == "patient" else founder()
                if scope != "founder":
                    expected["gee-com.html"] = patient()
                self.assertEqual(site.read_package(self.root, scope), (expected, REVISION))
        with self.assertRaises(ValueError):
            site.read_package(self.root, "all")

    def test_wrong_or_ambiguous_revision(self):
        for revision in ("X" * 16, "0" * 16, 123, None):
            self.answer.write_text(json.dumps({"Outputs": {"Revision": {"Value": revision}}}))
            with self.assertRaises(ValueError):
                site.read_package(self.root, "patient")
        self.answer.write_text('{"Outputs":{"Revision":{"Value":"zero","Value":"' + REVISION + '"}}}')
        with self.assertRaises(ValueError):
            site.read_package(self.root, "both")

    def test_invalid_archives(self):
        with warnings.catch_warnings():
            warnings.simplefilter("ignore", UserWarning)
            items = list(founder().items())
            link = zipfile.ZipInfo("Project-G.svg")
            link.external_attr = (stat.S_IFLNK | 0o777) << 16
            for rows in (items[:2], items + [items[1]], items[:2] + [items[1]],
                         items[:2] + [("../Project-G.svg", items[2][1])],
                         items[:2] + [(link, items[2][1])],
                         items[:2] + [("Project-G.svg", b"x" * (site.FOUNDER["Project-G.svg"] + 1))]):
                self.archive(rows)
                with self.assertRaises(ValueError):
                    site.read_package(self.root, "founder")
        (self.root / "public.zip").write_bytes(b"bad")
        with self.assertRaises(ValueError):
            site.read_package(self.root, "founder")

    def test_rejects_active_or_private_values(self):
        for name, target, change in (
            ("index.html", b"/rights", b"/private"),
            ("index.html", b"</form>", b'<input type="password"></form>'),
            ("index.html", b"ENTRY_NONCE", b"invalid"),
            ("index.html", b'value="0"', b'value="3"'),
            ("style.css", b"navy", b"url(https://example.invalid/)"),
            ("Project-G.svg", b"</svg>", b"<script>bad</script></svg>"),
            ("Project-G.svg", b"</svg>", b'<use href="https://example.invalid/"/></svg>'),
        ):
            entries = founder()
            entries[name] = entries[name].replace(target, change)
            self.archive(entries.items())
            with self.assertRaises(ValueError):
                site.read_package(self.root, "founder")

    def test_incomplete_patient_page_or_wrong_nonce(self):
        for remove in (b"VISITORS", b"<!--GEE_PAGE-->", b"<!--GEE_ESSAY-->", b"GEE_NONCE", b"</html>"):
            self.patient.write_bytes(patient().replace(remove, b"", 1))
            with self.assertRaises(ValueError):
                site.read_package(self.root, "patient")
        self.patient.unlink()
        self.patient.symlink_to(self.answer)
        with self.assertRaises(ValueError):
            site.read_package(self.root, "patient")

    def test_packed_styles_and_records(self):
        self.patient.write_bytes(patient("body{color:navy}\0" + ROWS))
        site.read_package(self.root, "kb")
        for rows in ("body{}\0[]", "body{}\0\0" + ROWS, "\0" + ROWS,
                     "body{background:url(https://example.invalid/)}\0" + ROWS):
            self.patient.write_bytes(patient(rows))
            with self.assertRaises(ValueError):
                site.read_package(self.root, "kb")

    def test_both_catalogues_required_and_equal_for_kb(self):
        for rows in ("[]", ROWS.replace("Guide", "Changed"), "bad"):
            self.patient.write_bytes(patient(rows))
            with self.assertRaises(ValueError):
                site.read_package(self.root, "kb")
        self.patient.write_bytes(patient().replace(b"mountKnowledgeBase", b""))
        with self.assertRaises(ValueError):
            site.read_package(self.root, "kb")


if __name__ == "__main__":
    unittest.main()
