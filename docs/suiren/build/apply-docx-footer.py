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
    value.text = text


def create_footer(kind):
    footer = ET.Element(word_tag("ftr"))
    paragraph = ET.SubElement(footer, word_tag("p"))
    if kind == "first":
        return ET.tostring(footer, encoding="utf-8", xml_declaration=True)

    properties = ET.SubElement(paragraph, word_tag("pPr"))

    border = ET.SubElement(properties, word_tag("pBdr"))
    top = ET.SubElement(border, word_tag("top"))
    top.set(word_tag("val"), "single")
    top.set(word_tag("sz"), "4")
    top.set(word_tag("space"), "5")
    top.set(word_tag("color"), "4B5563")
    spacing = ET.SubElement(properties, word_tag("spacing"))
    spacing.set(word_tag("before"), "0")
    spacing.set(word_tag("after"), "0")

    justification = ET.SubElement(properties, word_tag("jc"))
    justification.set(word_tag("val"), "right" if kind == "odd" else "left")
    if kind == "even":
        add_field(paragraph, "PAGE", "i")
        add_text(paragraph, " | ")
        add_field(paragraph, "STYLEREF 1", "Section title")
    elif kind == "odd":
        add_field(paragraph, "PAGE", "1")
    return ET.tostring(footer, encoding="utf-8", xml_declaration=True)


def add_footer_references(section, relationship_ids, is_break, is_cover):
    for reference in list(section.findall(word_tag("headerReference"))):
        section.remove(reference)
    for reference in list(section.findall(word_tag("footerReference"))):
        section.remove(reference)

    references = (
        ("default", relationship_ids["odd"]),
        ("even", relationship_ids["even"]),
        ("first", relationship_ids["first"]),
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
    numbering.set(word_tag("fmt"), "lowerRoman" if is_cover is False and is_break else "decimal")
    numbering.set(word_tag("start"), "1")
    insertion_point = next(
        (index for index, child in enumerate(section) if child.tag in {word_tag("cols"), word_tag("titlePg")}),
        len(section),
    )
    section.insert(insertion_point, numbering)

    if is_cover:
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
        (("odd", "footerOdd.xml"), ("even", "footerEven.xml"), ("first", "footerFirst.xml"))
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
    for filename in ("footerOdd.xml", "footerEven.xml", "footerFirst.xml"):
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


def footer_parts():
    return {
        "word/footerOdd.xml": create_footer("odd"),
        "word/footerEven.xml": create_footer("even"),
        "word/footerFirst.xml": create_footer("first"),
    }


def validate_package(package):
    document = ET.fromstring(package["word/document.xml"])
    body = document.find(f"{word_tag('body')}")
    sections = list(body.iter(word_tag("sectPr")))
    if len(sections) != 3:
        raise ValueError(f"Expected cover, front-matter, and main-matter sections; found {len(sections)}.")

    formats = []
    for section in sections:
        if section.findall(word_tag("headerReference")):
            raise ValueError("A running header reference remains in the DOCX.")
        if len(section.findall(word_tag("footerReference"))) != 3:
            raise ValueError("A DOCX section is missing an alternating footer reference.")
        number_format = section.find(word_tag("pgNumType"))
        formats.append(number_format.get(word_tag("fmt")) if number_format is not None else "")
        if number_format is None or number_format.get(word_tag("start")) != "1":
            raise ValueError("Each DOCX section must start its displayed page numbering at one.")
    if formats != ["decimal", "lowerRoman", "decimal"]:
        raise ValueError(f"Unexpected section page-number formats: {formats}.")
    if sections[0].find(word_tag("titlePg")) is None:
        raise ValueError("The cover section must use its unnumbered first-page footer.")

    settings = ET.fromstring(package["word/settings.xml"])
    if settings.find(word_tag("evenAndOddHeaders")) is None:
        raise ValueError("Alternating even/odd footers are not enabled.")

    odd_footer = ET.fromstring(package["word/footerOdd.xml"])
    even_footer = ET.fromstring(package["word/footerEven.xml"])
    first_footer = ET.fromstring(package["word/footerFirst.xml"])
    odd_fields = [node.text.strip() for node in odd_footer.iter(word_tag("instrText"))]
    even_fields = [node.text.strip() for node in even_footer.iter(word_tag("instrText"))]
    if odd_fields != ["PAGE"] or even_fields != ["PAGE", "STYLEREF 1"]:
        raise ValueError("The odd/even footers do not contain the expected page and section fields.")
    if " | " not in "".join(node.text or "" for node in even_footer.iter(word_tag("t"))):
        raise ValueError("The even-page footer is missing its section-title separator.")
    if list(first_footer.iter(word_tag("fldChar"))) or first_footer.find(f".//{word_tag('pBdr')}") is not None:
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
    cover_section = deepcopy(main_section)
    front_section = deepcopy(main_section)
    add_footer_references(cover_section, relationship_ids, True, True)
    add_footer_references(front_section, relationship_ids, True, False)
    add_footer_references(main_section, relationship_ids, False, False)

    body.insert(list(body).index(cover_paragraph) + 1, make_section_break(cover_section))
    body.insert(list(body).index(part_one_foundations), make_section_break(front_section))

    package["word/document.xml"] = ET.tostring(
        document_root, encoding="utf-8", xml_declaration=True
    )
    package["word/_rels/document.xml.rels"] = relationship_bytes
    package["word/settings.xml"] = add_settings(package["word/settings.xml"])
    package["[Content_Types].xml"] = add_content_types(package["[Content_Types].xml"])
    package.update(footer_parts())
    package = {
        name: contents
        for name, contents in package.items()
        if not (name.startswith("word/header") and name.endswith(".xml"))
        and not (name.startswith("word/_rels/header") and name.endswith(".rels"))
        and not (name.startswith("word/footer") and name.endswith(".xml") and name not in footer_parts())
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