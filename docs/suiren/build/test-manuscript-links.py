"""Check cross-file book links in Pandoc's HTML and DOCX output."""

import io
import subprocess
import unittest
import xml.etree.ElementTree as ET
import zipfile
from html.parser import HTMLParser
from pathlib import Path


FILTER = Path(__file__).resolve().parent.parent / "filters" / "suiren-filter.lua"
BOOK = FILTER.parent.parent
MARKDOWN = """\
# Introduction: Example

[chapter](070-chapter-01.md) [source](280-appendix-d-annotated-bibliography.md#evans-2003)
[web](220-chapter-13.md) [containers](230-chapter-14.md)
[experiments](240-chapter-15.md)
[unknown](outside.md) [web](https://example.org/doc.md) [missing](070-chapter-01.md#absent)
[existing](#evans-2003)

# Chapter 1: Example

## Details

# Chapter 13: Web Example

# Chapter 14: Container Example

# Chapter 15: Experiment Example

# Appendix D: Annotated Bibliography

### Evans, E. (2003) {#evans-2003}
"""


class HtmlLinks(HTMLParser):
    def __init__(self):
        super().__init__()
        self.links = []
        self.ids = set()

    def handle_starttag(self, tag, attrs):
        attributes = dict(attrs)
        if "id" in attributes:
            self.ids.add(attributes["id"])
        if tag == "a" and "href" in attributes:
            self.links.append(attributes["href"])


class ManuscriptLinksTest(unittest.TestCase):
    def render(self, output_format):
        return subprocess.run(
            ["pandoc", "--from=markdown", f"--to={output_format}",
             f"--lua-filter={FILTER}", "--output=-"],
            input=MARKDOWN.encode(), check=True, stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
        ).stdout

    def test_html_links_and_destinations(self):
        page = HtmlLinks()
        page.feed(self.render("html5").decode())
        self.assertIn("#chapter-1-example", page.links)
        self.assertIn("#chapter-13-web-example", page.links)
        self.assertIn("#chapter-14-container-example", page.links)
        self.assertIn("#chapter-15-experiment-example", page.links)
        self.assertIn("#evans-2003", page.links)
        self.assertIn("chapter-1-example", page.ids)
        self.assertIn("evans-2003", page.ids)
        self.assertIn("outside.md", page.links)
        self.assertIn("https://example.org/doc.md", page.links)
        self.assertIn("070-chapter-01.md#absent", page.links)

    def test_docx_links_and_destinations(self):
        namespaces = {"w": "http://schemas.openxmlformats.org/wordprocessingml/2006/main"}
        with zipfile.ZipFile(io.BytesIO(self.render("docx"))) as package:
            document = ET.fromstring(package.read("word/document.xml"))
            relationships = package.read("word/_rels/document.xml.rels").decode()
        anchor = "{" + namespaces["w"] + "}anchor"
        name = "{" + namespaces["w"] + "}name"
        links = [node.get(anchor) for node in document.findall(".//w:hyperlink", namespaces)]
        heading_bookmarks = {}
        for paragraph in document.findall(".//w:p", namespaces):
            text = "".join(node.text or "" for node in paragraph.findall(".//w:t", namespaces))
            bookmarks = paragraph.findall(".//w:bookmarkStart", namespaces)
            if bookmarks:
                heading_bookmarks[text] = bookmarks[0].get(name)
        self.assertIn(heading_bookmarks["Chapter 1: Example"], links)
        self.assertIn(heading_bookmarks["Chapter 13: Web Example"], links)
        self.assertIn(heading_bookmarks["Chapter 14: Container Example"], links)
        self.assertIn(heading_bookmarks["Chapter 15: Experiment Example"], links)
        self.assertIn(heading_bookmarks["Evans, E. (2003)"], links)
        self.assertIn("outside.md", relationships)
        self.assertIn("https://example.org/doc.md", relationships)
        self.assertIn("070-chapter-01.md#absent", relationships)

    @unittest.skipUnless((BOOK / "dist" / "suiren.docx").exists(), "Build the DOCX first")
    def test_built_docx_resolves_manuscript_links(self):
        manuscript_names = {path.name for path in (BOOK / "manuscript").glob("*.md")}
        with zipfile.ZipFile(BOOK / "dist" / "suiren.docx") as package:
            relationships = ET.fromstring(package.read("word/_rels/document.xml.rels"))
            document = ET.fromstring(package.read("word/document.xml"))
        external_manuscript_links = [
            entry.get("Target") for entry in relationships
            if entry.get("Target", "").split("#", 1)[0].split("/")[-1] in manuscript_names
        ]
        self.assertEqual([], external_manuscript_links)
        namespace = {"w": "http://schemas.openxmlformats.org/wordprocessingml/2006/main"}
        prefix = "{" + namespace["w"] + "}"
        bookmarks = {node.get(prefix + "name") for node in document.findall(".//w:bookmarkStart", namespace)}
        targets = {node.get(prefix + "anchor") for node in document.findall(".//w:hyperlink", namespace)} - {None}
        self.assertFalse(targets - bookmarks, f"Unresolved DOCX bookmarks: {targets - bookmarks}")


if __name__ == "__main__":
    unittest.main()