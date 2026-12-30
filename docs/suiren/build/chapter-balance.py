"""Count instructional and exercise prose in the Suiren chapter Markdown files.

The count is intentionally a reproducible editorial measure, not a claim about
pedagogical quality. It excludes headings, references, figure lines, and source
or diagram listings. Text fences inside exercise sections are counted because
portable prompt contracts are reader tasks, not instructional source examples.
"""

from __future__ import annotations

import re
from pathlib import Path


BOOK_ROOT = Path(__file__).resolve().parents[1]
MANUSCRIPT = BOOK_ROOT / "manuscript"
HEADING = re.compile(r"^\s{0,3}#{1,6}\s+(.+?)\s*#*\s*$")
WORD = re.compile(r"[\w]+(?:[’'-][\w]+)*", re.UNICODE)
LINK = re.compile(r"\[([^\]]+)\]\([^)]*\)")
URL = re.compile(r"https?://\S+")


def chapter_files() -> list[Path]:
    """Return existing and foundations chapter files in book order."""
    paths = list(MANUSCRIPT.glob("*-chapter-*.md"))
    paths.extend(MANUSCRIPT.glob("*-foundations.md"))
    return sorted(paths)


def word_count(text: str) -> int:
    """Count prose tokens after removing Markdown link destinations and URLs."""
    without_destinations = LINK.sub(r"\1", text)
    return len(WORD.findall(URL.sub("", without_destinations)))


def chapter_counts(path: Path) -> tuple[int, int]:
    """Return (instructional words, exercise words) under the published rules.

    Prose inside the lecture container is instructional until the chapter's
    "Check Your Intuition" section. Everything after the lecture container is
    exercise material, except the references section. Text-fenced prompt
    contracts in exercise material are included; other fenced blocks are
    excluded as source listings or diagrams.
    """
    instructional = 0
    exercises = 0
    in_lecture = False
    in_reference_section = False
    in_fence = False
    count_text_fence = False
    section_is_exercise = False

    for raw_line in path.read_text(encoding="utf-8").splitlines():
        line = raw_line.strip()

        if line.startswith("```"):
            if not in_fence:
                language = line[3:].strip().lower()
                in_fence = True
                count_text_fence = section_is_exercise and language == "text"
            else:
                in_fence = False
                count_text_fence = False
            continue

        if in_fence:
            if count_text_fence and not in_reference_section:
                exercises += word_count(line)
            continue

        if line == "::: lecture":
            in_lecture = True
            in_reference_section = False
            section_is_exercise = False
            continue
        if line == ":::":
            in_lecture = False
            in_reference_section = False
            section_is_exercise = True
            continue

        heading = HEADING.match(line)
        if heading:
            title = heading.group(1).strip().lower()
            if "further reading" in title or "references" in title:
                in_reference_section = True
            elif "check your intuition" in title:
                in_reference_section = False
                section_is_exercise = True
            elif not in_lecture and not in_reference_section:
                section_is_exercise = True
            continue

        if not line or line.startswith("!") or in_reference_section:
            continue

        # Front-matter title metadata is neither teaching prose nor an exercise.
        if not in_lecture and not section_is_exercise:
            continue

        count = word_count(line)
        if in_lecture and not section_is_exercise:
            instructional += count
        elif section_is_exercise:
            exercises += count

    return instructional, exercises


def main() -> None:
    """Print per-chapter counts and instructional-to-exercise ratios."""
    print("chapter\tinstructional_words\texercise_words\tratio")
    for path in chapter_files():
        instructional, exercises = chapter_counts(path)
        ratio = f"{instructional / exercises:.2f}:1" if exercises else "n/a"
        print(f"{path.name}\t{instructional}\t{exercises}\t{ratio}")


if __name__ == "__main__":
    main()