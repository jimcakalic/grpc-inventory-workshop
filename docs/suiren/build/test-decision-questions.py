"""Check decision-question numbering against the book's answer key."""

import re
import unittest
from pathlib import Path


BOOK = Path(__file__).resolve().parent.parent
MANUSCRIPT = BOOK / "manuscript"
ANSWER_KEY = MANUSCRIPT / "14-appendix-b-answer-key.md"
QUESTION_COUNTS = {1: 6, 2: 5, 3: 5, 4: 5, 5: 6, 6: 4, 8: 4, 9: 6, 10: 5, 13: 5, 14: 8, 15: 6}


class DecisionQuestionTest(unittest.TestCase):
    def test_questions_and_answers_are_contiguous(self):
        answers = ANSWER_KEY.read_text(encoding="utf-8")
        for chapter, expected in QUESTION_COUNTS.items():
            with self.subTest(chapter=chapter):
                text = (MANUSCRIPT / f"{chapter:02}-chapter-{chapter:02}.md").read_text(encoding="utf-8")
                question_section = re.search(
                    r"(?ms)^#{2,3} Check Your Intuition[ \t]*$\n(.*?)(?=^#{1,3} |\Z)", text
                )
                answer_section = re.search(
                    rf"(?ms)^## Chapter {chapter}:[^\n]*\n(.*?)(?=^## |\Z)", answers
                )
                self.assertIsNotNone(question_section)
                self.assertIsNotNone(answer_section)
                sequence = [str(number) for number in range(1, expected + 1)]
                self.assertEqual(sequence, re.findall(r"(?m)^(\d+)\. ", question_section.group(1)))
                self.assertEqual(sequence, re.findall(r"(?m)^(\d+)\. ", answer_section.group(1)))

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
                text = (MANUSCRIPT / f"{chapter:02}-chapter-{chapter:02}.md").read_text(encoding="utf-8")
                answer_section = re.search(
                    rf"(?ms)^## Chapter {chapter}:[^\n]*\n(.*?)(?=^## |\Z)", answers
                )
                self.assertIsNotNone(answer_section)
                self.assertIn(f"## Applied Exercise: {title}", text)
                self.assertIn(f"### Applied Exercise: {title}", answer_section.group(1))


if __name__ == "__main__":
    unittest.main()