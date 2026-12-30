"""Add alternating page-number footers and numbering sections to the DOCX."""

from copy import deepcopy
from pathlib import Path
import os
import re
import sys
import tempfile
import zipfile
import xml.etree.ElementTree as ET


WORD_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
PACKAGE_REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"
CONTENT_TYPE_NS = "http://schemas.openxmlformats.org/package/2006/content-types"
XML_NS = "http://www.w3.org/XML/1998/namespace"

ET.register_namespace("w", WORD_NS)
ET.register_namespace("r", REL_NS)


def word_tag(name):
    return f"{{{WORD_NS}}}{name}"


def paragraph_style(paragraph):
    style = paragraph.find(f"{word_tag('pPr')}/{word_tag('pStyle')}")
    return style.get(word_tag("val")) if style is not None else ""


def paragraph_text(paragraph):
    return "".join(node.text or "" for node in paragraph.iter(word_tag("t")))


def add_run_properties(run):
    properties = ET.SubElement(run, word_tag("rPr"))
    ET.SubElement(properties, word_tag("b"))
    color = ET.SubElement(properties, word_tag("color"))
    color.set(word_tag("val"), "4B5563")
    size = ET.SubElement(properties, word_tag("sz"))
    size.set(word_tag("val"), "16")


def add_field(paragraph, instruction, fallback):
    begin_run = ET.SubElement(paragraph, word_tag("r"))
    add_run_properties(begin_run)
    begin = ET.SubElement(begin_run, word_tag("fldChar"))
    begin.set(word_tag("fldCharType"), "begin")

    instruction_run = ET.SubElement(paragraph, word_tag("r"))
    add_run_properties(instruction_run)
    instruction_text = ET.SubElement(instruction_run, word_tag("instrText"))
    instruction_text.set(f"{{{XML_NS}}}space", "preserve")
    instruction_text.text = f" {instruction} "

    result_run = ET.SubElement(paragraph, word_tag("r"))
    add_run_properties(result_run)
    separator = ET.SubElement(result_run, word_tag("fldChar"))
    separator.set(word_tag("fldCharType"), "separate")
    displayed_value = ET.SubElement(result_run, word_tag("t"))
    displayed_value.text = fallback

    end_run = ET.SubElement(paragraph, word_tag("r"))
    add_run_properties(end_run)
    end = ET.SubElement(end_run, word_tag("fldChar"))
    end.set(word_tag("fldCharType"), "end")


def add_text(paragraph, text):
    run = ET.SubElement(paragraph, word_tag("r"))
    add_run_properties(run)
    value = ET.SubElement(run, word_tag("t"))
    value.set(f"{{{XML_NS}}}space", "preserve")
    value.text = text


def create_footer(kind, text_width):
    footer = ET.Element(word_tag("ftr"))
    paragraph = ET.SubElement(footer, word_tag("p"))
    if kind == "cover":
        return ET.tostring(footer, encoding="utf-8", xml_declaration=True)

    properties = ET.SubElement(paragraph, word_tag("pPr"))

    border = ET.SubElement(properties, word_tag("pBdr"))
    top = ET.SubElement(border, word_tag("top"))
    top.set(word_tag("val"), "single")
    top.set(word_tag("sz"), "4")
    top.set(word_tag("space"), "3")
    top.set(word_tag("color"), "4B5563")
    tabs = ET.SubElement(properties, word_tag("tabs"))
    right_tab = ET.SubElement(tabs, word_tag("tab"))
    right_tab.set(word_tag("val"), "right")
    right_tab.set(word_tag("pos"), str(text_width))
    spacing = ET.SubElement(properties, word_tag("spacing"))
    spacing.set(word_tag("before"), "0")
    spacing.set(word_tag("after"), "0")
    spacing.set(word_tag("line"), "240")
    spacing.set(word_tag("lineRule"), "auto")
    indentation = ET.SubElement(properties, word_tag("ind"))
    indentation.set(word_tag("left"), "0")
    indentation.set(word_tag("right"), "0")

    justification = ET.SubElement(properties, word_tag("jc"))
    justification.set(word_tag("val"), "right" if kind in {"odd", "first"} else "left")
    if kind == "even":
        add_field(paragraph, "PAGE", "i")
        add_text(paragraph, "  |  ")
        add_field(paragraph, "STYLEREF 1", "Section title")
    elif kind == "odd":
        add_field(paragraph, "STYLEREF 1", "Section title")
        add_text(paragraph, "  |  ")
        add_field(paragraph, "PAGE", "1")
    elif kind == "first":
        add_field(paragraph, "PAGE", "1")
    return ET.tostring(footer, encoding="utf-8", xml_declaration=True)


def add_footer_references(
    section, relationship_ids, is_break, is_cover, number_format, restart_numbering
):
    for reference in list(section.findall(word_tag("headerReference"))):
        section.remove(reference)
    for reference in list(section.findall(word_tag("footerReference"))):
        section.remove(reference)

    references = (
        ("default", relationship_ids["odd"]),
        ("even", relationship_ids["even"]),
        ("first", relationship_ids["cover"] if is_cover else relationship_ids["first"]),
    )
    for position, (kind, relationship_id) in enumerate(references):
        reference = ET.Element(word_tag("footerReference"))
        reference.set(word_tag("type"), kind)
        reference.set(f"{{{REL_NS}}}id", relationship_id)
        section.insert(position, reference)

    for name in ("type", "pgNumType", "titlePg"):
        element = section.find(word_tag(name))
        if element is not None:
            section.remove(element)

    if is_break:
        section_type = ET.Element(word_tag("type"))
        section_type.set(word_tag("val"), "nextPage")
        section.insert(len(references), section_type)

    numbering = ET.Element(word_tag("pgNumType"))
    numbering.set(word_tag("fmt"), number_format)
    if restart_numbering:
        numbering.set(word_tag("start"), "1")
    insertion_point = next(
        (index for index, child in enumerate(section) if child.tag in {word_tag("cols"), word_tag("titlePg")}),
        len(section),
    )
    section.insert(insertion_point, numbering)

    title_page = ET.Element(word_tag("titlePg"))
    insertion_point = next(
        (index for index, child in enumerate(section)
         if child.tag in {word_tag("textDirection"), word_tag("bidi"), word_tag("rtlGutter"), word_tag("docGrid"), word_tag("printerSettings")}),
        len(section),
    )
    section.insert(insertion_point, title_page)


def add_settings(settings_bytes):
    root = ET.fromstring(settings_bytes)
    for name in ("evenAndOddHeaders", "updateFields"):
        for existing in list(root.findall(word_tag(name))):
            root.remove(existing)
    ET.SubElement(root, word_tag("evenAndOddHeaders"))
    update_fields = ET.SubElement(root, word_tag("updateFields"))
    update_fields.set(word_tag("val"), "true")
    return ET.tostring(root, encoding="utf-8", xml_declaration=True)


def add_relationships(relationships_bytes):
    root = ET.fromstring(relationships_bytes)
    footer_type = f"{REL_NS}/footer"
    header_type = f"{REL_NS}/header"
    for relationship in list(root):
        if relationship.get("Type", "").startswith((footer_type, header_type)):
            root.remove(relationship)

    used_ids = {
        int(match.group(1))
        for relationship in root
        if (match := re.fullmatch(r"rId(\d+)", relationship.get("Id", "")))
    }
    next_id = max(used_ids, default=0) + 1
    relationship_ids = {}
    for offset, (kind, filename) in enumerate(
        (
            ("odd", "footerOdd.xml"),
            ("even", "footerEven.xml"),
            ("first", "footerFirst.xml"),
            ("cover", "footerCover.xml"),
        )
    ):
        relationship_id = f"rId{next_id + offset}"
        relationship_ids[kind] = relationship_id
        relationship = ET.SubElement(root, f"{{{PACKAGE_REL_NS}}}Relationship")
        relationship.set("Id", relationship_id)
        relationship.set("Type", footer_type)
        relationship.set("Target", filename)
    return ET.tostring(root, encoding="utf-8", xml_declaration=True), relationship_ids


def add_content_types(content_types_bytes):
    root = ET.fromstring(content_types_bytes)
    for item in list(root):
        if item.tag == f"{{{CONTENT_TYPE_NS}}}Override" and item.get("PartName", "").startswith(
            ("/word/footer", "/word/header")
        ):
            root.remove(item)
    for filename in ("footerOdd.xml", "footerEven.xml", "footerFirst.xml", "footerCover.xml"):
        override = ET.SubElement(root, f"{{{CONTENT_TYPE_NS}}}Override")
        override.set("PartName", f"/word/{filename}")
        override.set(
            "ContentType",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml",
        )
    return ET.tostring(root, encoding="utf-8", xml_declaration=True)


def make_section_break(section):
    paragraph = ET.Element(word_tag("p"))
    properties = ET.SubElement(paragraph, word_tag("pPr"))
    properties.append(section)
    return paragraph


def footer_text_width(section):
    page_size = section.find(word_tag("pgSz"))
    page_margins = section.find(word_tag("pgMar"))
    width = int(page_size.get(word_tag("w"), "12240")) if page_size is not None else 12240
    left = int(page_margins.get(word_tag("left"), "1440")) if page_margins is not None else 1440
    right = int(page_margins.get(word_tag("right"), "1440")) if page_margins is not None else 1440
    available_width = width - left - right
    if available_width <= 0:
        raise ValueError("The DOCX page margins leave no room for footer text.")
    return available_width


def footer_parts(text_width):
    return {
        "word/footerOdd.xml": create_footer("odd", text_width),
        "word/footerEven.xml": create_footer("even", text_width),
        "word/footerFirst.xml": create_footer("first", text_width),
        "word/footerCover.xml": create_footer("cover", text_width),
    }


def validate_package(package):
    document = ET.fromstring(package["word/document.xml"])
    body = document.find(f"{word_tag('body')}")
    sections = list(body.iter(word_tag("sectPr")))
    main_headings = [
        paragraph
        for paragraph in body.findall(word_tag("p"))
        if paragraph_style(paragraph) == "Heading1"
        and paragraph_text(paragraph).startswith(("Part I Foundations:", "Chapter ", "Part ", "Appendix "))
    ]
    if len(sections) != len(main_headings) + 2:
        raise ValueError(
            "Expected a cover, front matter, and one numbered section per main-matter heading; "
            f"found {len(sections)} sections for {len(main_headings)} headings."
        )

    formats = []
    for index, section in enumerate(sections):
        if section.findall(word_tag("headerReference")):
            raise ValueError("A running header reference remains in the DOCX.")
        if len(section.findall(word_tag("footerReference"))) != 3:
            raise ValueError("A DOCX section is missing an alternating footer reference.")
        number_format = section.find(word_tag("pgNumType"))
        formats.append(number_format.get(word_tag("fmt")) if number_format is not None else "")
        should_restart = index < 3
        if number_format is None or (number_format.get(word_tag("start")) == "1") != should_restart:
            raise ValueError("Page numbering must restart only for the cover, front matter, and Foundations.")
        if section.find(word_tag("titlePg")) is None:
            raise ValueError("Every page-numbered section must use a title-free opening footer.")
    if formats[:3] != ["decimal", "lowerRoman", "decimal"] or any(
        number_format != "decimal" for number_format in formats[3:]
    ):
        raise ValueError(f"Unexpected section page-number formats: {formats}.")
    if sections[0].find(word_tag("titlePg")) is None:
        raise ValueError("The cover section must use its unnumbered first-page footer.")

    settings = ET.fromstring(package["word/settings.xml"])
    if settings.find(word_tag("evenAndOddHeaders")) is None:
        raise ValueError("Alternating even/odd footers are not enabled.")

    odd_footer = ET.fromstring(package["word/footerOdd.xml"])
    even_footer = ET.fromstring(package["word/footerEven.xml"])
    first_footer = ET.fromstring(package["word/footerFirst.xml"])
    cover_footer = ET.fromstring(package["word/footerCover.xml"])
    odd_alignment = odd_footer.find(f".//{word_tag('pPr')}/{word_tag('jc')}")
    even_alignment = even_footer.find(f".//{word_tag('pPr')}/{word_tag('jc')}")
    if odd_alignment is None or odd_alignment.get(word_tag("val")) != "right":
        raise ValueError("The odd-page footer must be aligned to the right edge.")
    if even_alignment is None or even_alignment.get(word_tag("val")) != "left":
        raise ValueError("The even-page footer must be aligned to the left edge.")
    odd_fields = [node.text.strip() for node in odd_footer.iter(word_tag("instrText"))]
    even_fields = [node.text.strip() for node in even_footer.iter(word_tag("instrText"))]
    first_fields = [node.text.strip() for node in first_footer.iter(word_tag("instrText"))]
    if odd_fields != ["STYLEREF 1", "PAGE"] or even_fields != ["PAGE", "STYLEREF 1"]:
        raise ValueError("The odd/even footers do not contain the expected page and section fields.")
    if first_fields != ["PAGE"]:
        raise ValueError("Section-opening footers must show the page number without a title.")
    if "  |  " not in "".join(node.text or "" for node in even_footer.iter(word_tag("t"))):
        raise ValueError("The even-page footer is missing its section-title separator.")
    if "  |  " not in "".join(node.text or "" for node in odd_footer.iter(word_tag("t"))):
        raise ValueError("The odd-page footer is missing its section-title separator.")
    if first_footer.find(f".//{word_tag('pBdr')}") is None:
        raise ValueError("Section-opening footers must retain the full-width rule.")
    for footer in (odd_footer, even_footer, first_footer):
        border = footer.find(f".//{word_tag('pBdr')}/{word_tag('top')}")
        if border is None or border.get(word_tag("space")) != "3":
            raise ValueError("Numbered footers must use a rule with a small text gap.")
        if any(
            run.find(f"{word_tag('rPr')}/{word_tag('b')}") is None
            for run in footer.iter(word_tag("r"))
        ):
            raise ValueError("Footer text and page-number fields must be bold.")
    if list(cover_footer.iter(word_tag("fldChar"))) or cover_footer.find(f".//{word_tag('pBdr')}") is not None:
        raise ValueError("The cover footer must not display a page number or rule.")


def apply_footer(docx_path):
    with zipfile.ZipFile(docx_path, "r") as source:
        original_entries = source.infolist()
        package = {entry.filename: source.read(entry.filename) for entry in original_entries}

    document_root = ET.fromstring(package["word/document.xml"])
    body = document_root.find(f"{word_tag('body')}")
    if body is None:
        raise ValueError("The DOCX has no Word document body.")

    section_properties = list(body.iter(word_tag("sectPr")))
    if len(section_properties) != 1:
        raise ValueError("Expected an unsectioned Pandoc DOCX before adding footer sections.")
    main_section = section_properties[0]

    paragraphs = list(body.findall(word_tag("p")))
    cover_paragraph = next(
        (
            paragraph
            for paragraph in paragraphs
            if paragraph_style(paragraph) == "Title"
            and paragraph.find(f".//{word_tag('drawing')}") is not None
        ),
        None,
    )
    part_one_foundations = next(
        (
            paragraph
            for paragraph in paragraphs
            if paragraph_style(paragraph) == "Heading1"
            and paragraph_text(paragraph).startswith("Part I Foundations:")
        ),
        None,
    )
    if cover_paragraph is None or part_one_foundations is None:
        raise ValueError("Could not locate the cover image and Part I foundations heading in the Pandoc DOCX.")
    body_children = list(body)
    if body_children.index(cover_paragraph) >= body_children.index(part_one_foundations):
        raise ValueError("The cover image must precede the Part I foundations heading.")

    relationship_bytes, relationship_ids = add_relationships(package["word/_rels/document.xml.rels"])
    text_width = footer_text_width(main_section)
    cover_section = deepcopy(main_section)
    front_section = deepcopy(main_section)
    add_footer_references(cover_section, relationship_ids, True, True, "decimal", True)
    add_footer_references(front_section, relationship_ids, True, False, "lowerRoman", True)
    add_footer_references(main_section, relationship_ids, False, False, "decimal", False)

    body.insert(list(body).index(cover_paragraph) + 1, make_section_break(cover_section))
    body.insert(list(body).index(part_one_foundations), make_section_break(front_section))

    body_children = list(body)
    foundations_index = body_children.index(part_one_foundations)
    chapter_headings = [
        paragraph
        for paragraph in body_children
        if paragraph.tag == word_tag("p")
        if paragraph_style(paragraph) == "Heading1"
        and body_children.index(paragraph) > foundations_index
        and paragraph_text(paragraph).startswith(("Chapter ", "Part ", "Appendix "))
    ]
    for index, heading in enumerate(chapter_headings):
        chapter_section = deepcopy(main_section)
        add_footer_references(
            chapter_section,
            relationship_ids,
            True,
            False,
            "decimal",
            index == 0,
        )
        body.insert(list(body).index(heading), make_section_break(chapter_section))

    package["word/document.xml"] = ET.tostring(
        document_root, encoding="utf-8", xml_declaration=True
    )
    package["word/_rels/document.xml.rels"] = relationship_bytes
    package["word/settings.xml"] = add_settings(package["word/settings.xml"])
    package["[Content_Types].xml"] = add_content_types(package["[Content_Types].xml"])
    package.update(footer_parts(text_width))
    package = {
        name: contents
        for name, contents in package.items()
        if not (name.startswith("word/header") and name.endswith(".xml"))
        and not (name.startswith("word/_rels/header") and name.endswith(".rels"))
        and not (
            name.startswith("word/footer")
            and name.endswith(".xml")
            and name not in footer_parts(text_width)
        )
    }
    validate_package(package)

    temporary_path = None
    try:
        with tempfile.NamedTemporaryFile(
            prefix=f".{docx_path.stem}-", suffix=".docx", dir=docx_path.parent, delete=False
        ) as temporary_file:
            temporary_path = Path(temporary_file.name)
        with zipfile.ZipFile(temporary_path, "w", zipfile.ZIP_DEFLATED) as target:
            for entry in original_entries:
                if entry.filename in package:
                    target.writestr(entry, package.pop(entry.filename))
            for name, contents in package.items():
                target.writestr(name, contents)
        os.replace(temporary_path, docx_path)
    except Exception:
        if temporary_path is not None:
            temporary_path.unlink(missing_ok=True)
        raise


def main(arguments):
    if len(arguments) != 2:
        print("Usage: apply-docx-footer.py <suiren.docx>", file=sys.stderr)
        return 2
    docx_path = Path(arguments[1])
    if not docx_path.is_file():
        print(f"DOCX file not found: {docx_path}", file=sys.stderr)
        return 1
    try:
        apply_footer(docx_path)
    except (OSError, ValueError, zipfile.BadZipFile, ET.ParseError) as error:
        print(f"Could not apply DOCX page footers: {error}", file=sys.stderr)
        return 1
    print(f"Added alternating page footers to {docx_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))