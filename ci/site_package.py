"""Select only the public pages from an archive already verified by fetch_release."""
import base64
from html.parser import HTMLParser
import io
import json
from pathlib import Path
import re
import stat
import xml.etree.ElementTree as ET
import zipfile
import zlib


MIB = 1024 * 1024
FOUNDER = {"index.html": 5 * MIB, "style.css": MIB, "Project-G.svg": 256 * 1024}
PATIENT = "gee-com.html"


def _check(ok, reason):
    if not ok:
        raise ValueError(reason)


def _read(path, limit):
    info = path.lstat()
    _check(stat.S_ISREG(info.st_mode) and 0 < info.st_size <= limit, "Invalid release file.")
    with path.open("rb") as stream:
        data = stream.read(limit + 1)
    _check(len(data) == info.st_size, "Changed release file.")
    return data


def _unique(items):
    obj = dict(items)
    _check(len(obj) == len(items), "Duplicate JSON field.")
    return obj


def _revision(data):
    try:
        template = json.loads(data.decode(), object_pairs_hook=_unique)
        revision = template["Outputs"]["Revision"]["Value"]
    except (KeyError, TypeError, RecursionError, ValueError) as exc:
        raise ValueError("Invalid answer template.") from exc
    _check(isinstance(revision, str) and re.fullmatch("[0-9a-f]{16}", revision),
           "Invalid public answer revision.")
    return revision


def _unpack(data):
    # Read fixed names into memory. Nothing from the nested archive becomes a path.
    result = {}
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            members = archive.infolist()
            _check(len(members) == len(FOUNDER) and {m.orig_filename for m in members} == FOUNDER.keys(),
                   "Unexpected public archive contents.")
            for member in members:
                name = member.orig_filename
                _check(member.filename == name and 0 < member.file_size <= FOUNDER[name]
                       and stat.S_IFMT(member.external_attr >> 16) in (0, stat.S_IFREG)
                       and not member.external_attr & 0x10 and not member.flag_bits & 1
                       and member.compress_type in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED),
                       "Invalid public archive member.")
                with archive.open(member) as stream:
                    result[name] = stream.read(FOUNDER[name] + 1)
                _check(len(result[name]) == member.file_size, "Truncated public archive member.")
    except (zipfile.BadZipFile, RuntimeError, zlib.error, EOFError) as exc:
        raise ValueError("Invalid public ZIP.") from exc
    return result


class _Page(HTMLParser):
    """Check public template boundaries. The release tests verify script behaviour."""

    def __init__(self, patient):
        super().__init__()
        self.patient = patient
        self.forms = 0
        self.roles = []

    def handle_starttag(self, tag, pairs):
        attrs = dict(pairs)
        _check(tag not in {"base", "embed", "object", "iframe"}
               and not any(k.startswith("on") or k == "formaction" for k in attrs),
               "Unexpected public page element.")
        if tag in ("script", "style"):
            allowed = {"GEE_NONCE"} if self.patient else {"ENTRY_NONCE", "BOOK_NONCE"}
            _check(attrs.get("nonce") in allowed and "src" not in attrs, "Unexpected active resource.")
        if tag == "form":
            _check(not self.patient and attrs.get("id") == "auth" and attrs.get("method") == "post"
                   and attrs.get("action") == "/rights", "Unexpected form.")
            self.forms += 1
        if tag == "input":
            _check((attrs.get("type") or "").lower() not in ("password", "file")
                   and attrs.get("name") in (None, "nickname", "rights", "waiver", "role"),
                   "Private input on a public page.")
            if attrs.get("name") == "role" and attrs.get("type") == "radio":
                self.roles.append(attrs.get("value"))


def _page(text, revision=None):
    _check(text.lower().startswith("<!doctype html>") and text.rstrip().endswith("</html>")
           and text.count("</html>") == 1 and "Project Gee" in text and "\x00" not in text,
           "Incomplete public document.")
    page = _Page(revision is not None)
    page.feed(text)
    page.close()
    if revision is not None:
        _check(text.count("VISITORS") == 1 and '<script nonce="GEE_NONCE">' in text
               and '<style nonce="GEE_NONCE">' in text
               and re.findall(r'"version"\s*:\s*"([0-9a-f]{16})"', text) == [revision],
               "Patient page and answer revision do not agree.")
    else:
        _check(page.forms == 1 and page.roles == ["0", "1", "2", "3"]
               and all(token in text for token in ('href="/style.css"', 'href="/Project-G.svg"',
                                                   "gee-launch", "ENTRY_NONCE", "BOOK_NONCE")),
               "Incomplete founder site.")


def _assets(files):
    css = files["style.css"].decode()
    _check("{" in css and "}" in css and not re.search(r"@import|url\s*\(|<|\x00", css, re.I),
           "Invalid public style sheet.")
    svg = files["Project-G.svg"].decode()
    _check(not re.search(r"<!(?!--)|<\?", svg), "Unexpected SVG declarations.")
    try:
        root = ET.fromstring(svg)
    except ET.ParseError as exc:
        raise ValueError("Malformed public logo.") from exc
    ns = "{http://www.w3.org/2000/svg}"
    _check(root.tag == ns + "svg" and len(root) > 0, "Missing public logo.")
    shapes = {"svg", "title", "g", "path", "circle", "defs", "linearGradient", "stop", "clipPath", "use"}
    for element in root.iter():
        _check(element.tag.startswith(ns) and element.tag[len(ns):] in shapes, "Unexpected logo element.")
        for key, val in element.attrib.items():
            name = key.split("}")[-1].lower()
            _check(not name.startswith("on") and name != "style"
                   and (name != "href" or val.startswith("#"))
                   and not re.search(r"url\s*\((?!#)", val, re.I), "Unexpected logo reference.")


def _catalogue(text, packed):
    start = '<div id="kb-catalogue" hidden>'
    _check(text.count(start) == 1 and "mountKnowledgeBase" in text and "/rights/data-sources" in text,
           "Missing public source browser.")
    data = text.split(start, 1)[1].split("</div>", 1)[0].encode()
    if packed:
        decoder = zlib.decompressobj()
        try:
            data = decoder.decompress(base64.b64decode(data, validate=True), 4 * MIB)
        except zlib.error as exc:
            raise ValueError("Invalid source catalogue.") from exc
        _check(decoder.eof and not decoder.unused_data, "Truncated or oversized source catalogue.")
        # The new bundle uses CSS + NUL + JSON. Older releases contain only JSON.
        if b"\0" in data:
            css, data = data.split(b"\0", 1)
            _check(css.strip() and b"\0" not in data and b"{" in css and b"}" in css
                   and not re.search(rb"@import|url\s*\(|</style", css, re.I),
                   "Unexpected embedded catalogue stylesheet.")
    rows = json.loads(data.decode(), object_pairs_hook=_unique)
    _check(isinstance(rows, list) and rows and all(
        isinstance(row, dict) and row.get("title") and row.get("note")
        and isinstance(row.get("url"), str) and row["url"].startswith("https://") for row in rows
    ), "Invalid public sources.")
    return rows


def read_package(folder, scope):
    """Return the exact publishable bytes for the requested scope and the answer revision."""
    _check(scope in ("patient", "founder", "both", "kb"), "Unknown site scope.")
    root = Path(folder)
    revision = _revision(_read(root / "gee-answer.json", 2 * MIB))
    files = {}
    if scope != "patient":
        files = _unpack(_read(root / "public.zip", 8 * MIB))
        _assets(files)
        founder = files["index.html"].decode()
        _page(founder)
    if scope != "founder":
        files[PATIENT] = _read(root / PATIENT, 8 * MIB)
        docs = files[PATIENT].decode().split("<!--GEE_ESSAY-->")
        _check(len(docs) == 2 and docs[0].count("<!--GEE_PAGE-->") == 4, "Missing patient routes.")
        for document in docs:
            _page(document, revision)
    if scope == "kb":
        _check(_catalogue(founder, False) == _catalogue(docs[0], True),
               "Public source catalogues disagree.")
    return files, revision
