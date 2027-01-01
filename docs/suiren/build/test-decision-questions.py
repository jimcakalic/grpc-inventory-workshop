"""Check intuition-question numbering and answer presence across the book."""

import re
import unittest
from pathlib import Path


BOOK = Path(__file__).resolve().parent.parent
MANUSCRIPT = BOOK / "manuscript"
ANSWER_KEY = MANUSCRIPT / "260-appendix-b-answer-key.md"
QUESTION_COUNTS = {1: 6, 2: 5, 3: 5, 4: 6, 5: 6, 6: 4, 7: 5, 8: 4,
                   9: 6, 10: 5, 11: 4, 12: 4, 13: 5, 14: 8, 15: 6}
FOUNDATIONS = {
    "I": ("060-part-i-foundations.md", 3),
    "II": ("100-part-ii-foundations.md", 4),
    "III": ("140-part-iii-foundations.md", 4),
    "IV": ("180-part-iv-foundations.md", 4),
}


def chapter_path(chapter):
    matches = list(MANUSCRIPT.glob(f"*-chapter-{chapter:02}.md"))
    if len(matches) != 1:
        raise ValueError(f"Expected exactly one file for chapter {chapter}, found {len(matches)}")
    return matches[0]


class DecisionQuestionTest(unittest.TestCase):
    def assert_questions_and_answers(self, text, answers, heading, expected):
        question_section = re.search(
            r"(?ms)^#{2,3} Check Your Intuition[ \t]*$\n(.*?)(?=^#{1,3} |\Z)", text
        )
        answer_section = re.search(
            rf"(?ms)^## {heading}:[^\n]*\n(.*?)(?=^## |\Z)", answers
        )
        self.assertIsNotNone(question_section, "Missing Check Your Intuition section")
        self.assertIsNotNone(answer_section, f"Missing answer section for {heading}")
        sequence = [str(number) for number in range(1, expected + 1)]
        self.assertEqual(sequence, re.findall(r"(?m)^(\d+)\. ", question_section.group(1)))
        self.assertEqual(sequence, re.findall(r"(?m)^(\d+)\. ", answer_section.group(1)))
        entries = re.findall(
            r"(?ms)^\d+\. [^\n]*\n(.*?)(?=^\d+\. |^#{2,3} |\Z)",
            answer_section.group(1),
        )
        self.assertEqual(expected, len(entries))
        for number, reasoning in enumerate(entries, 1):
            self.assertRegex(reasoning, r"(?m)^ {2,}\S", f"Missing reasoning for {heading} answer {number}")

    def test_questions_and_answers_are_contiguous(self):
        answers = ANSWER_KEY.read_text(encoding="utf-8")
        for chapter, expected in QUESTION_COUNTS.items():
            with self.subTest(chapter=chapter):
                text = chapter_path(chapter).read_text(encoding="utf-8")
                self.assert_questions_and_answers(text, answers, f"Chapter {chapter}", expected)
        for part, (filename, expected) in FOUNDATIONS.items():
            with self.subTest(part=part):
                text = (MANUSCRIPT / filename).read_text(encoding="utf-8")
                self.assert_questions_and_answers(text, answers, f"Part {part} Foundations", expected)

    def test_missing_or_misnumbered_answers_are_rejected(self):
        text = "## Check Your Intuition\n\n1. First?\n2. Second?\n"
        valid = "## Chapter 1: Example\n1. First?\n   First answer.\n2. Second?\n   Second answer.\n"
        self.assert_questions_and_answers(text, valid, "Chapter 1", 2)
        for invalid in (
            valid.replace("2. Second?", "3. Second?"),
            valid.replace("   Second answer.", "\nUnrelated unindented text."),
            valid.replace("## Chapter 1:", "## Chapter 2:"),
        ):
            with self.subTest(invalid=invalid), self.assertRaises(AssertionError):
                self.assert_questions_and_answers(text, invalid, "Chapter 1", 2)
        with self.assertRaises(AssertionError):
            self.assert_questions_and_answers(text.replace("2. Second?", "3. Second?"), valid, "Chapter 1", 2)

    def test_selected_applied_exercises_have_guidance(self):
        answers = ANSWER_KEY.read_text(encoding="utf-8")
        for chapter, title in (
            (6, "Choose a Commit Boundary"),
            (8, "Compare Placement Decisions"),
            (13, "Design a Shard-Recovery Evidence Ledger"),
            (14, "Read the Container Replay and Drain Drill"),
            (14, "Design a Secure Drain Evidence Ledger"),
        ):
            with self.subTest(chapter=chapter):
                text = chapter_path(chapter).read_text(encoding="utf-8")
                answer_section = re.search(
                    rf"(?ms)^## Chapter {chapter}:[^\n]*\n(.*?)(?=^## |\Z)", answers
                )
                self.assertIsNotNone(answer_section)
                self.assertIn(f"## Applied Exercise: {title}", text)
                self.assertIn(f"### Applied Exercise: {title}", answer_section.group(1))


if __name__ == "__main__":
    unittest.main()