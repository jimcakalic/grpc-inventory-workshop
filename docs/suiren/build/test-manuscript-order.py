"""Check the approved assembly and chapter-balance ordering."""

import importlib.util
import re
import unittest
from pathlib import Path
from unittest.mock import patch


BUILD = Path(__file__).resolve().parent
MANUSCRIPT = BUILD.parent / "manuscript"
SUFFIXES = (
    "title-page", "preface", "technical-requirements", "intro-agents-and-objects",
    "how-to-use-this-book", "part-i-foundations", "chapter-01", "chapter-02",
    "chapter-03", "part-ii-foundations", "chapter-04", "chapter-05", "chapter-06",
    "part-iii-foundations", "chapter-07", "chapter-08", "chapter-09",
    "part-iv-foundations", "chapter-10", "chapter-11", "chapter-12", "chapter-13",
    "chapter-14", "chapter-15", "appendix-a-authoring-transparency",
    "appendix-b-answer-key", "appendix-c-principles-and-practices",
    "appendix-d-annotated-bibliography",
)
EXPECTED = [f"{index * 10:03}-{suffix}.md" for index, suffix in enumerate(SUFFIXES, 1)]


class ManuscriptOrderTest(unittest.TestCase):
    def test_assembly_lists_match_approved_order(self):
        for script in ("build.ps1", "build.sh"):
            with self.subTest(script=script):
                text = (BUILD / script).read_text(encoding="utf-8")
                names = re.findall(r"manuscript[/\\]([^\"/\\]+\.md)", text)
                self.assertEqual(EXPECTED, names)
        for name in EXPECTED:
            with self.subTest(name=name):
                self.assertTrue((MANUSCRIPT / name).is_file())

    def test_balance_files_follow_assembly_order(self):
        spec = importlib.util.spec_from_file_location("chapter_balance", BUILD / "chapter-balance.py")
        balance = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(balance)
        expected = [name for name in EXPECTED if "-chapter-" in name or name.endswith("-foundations.md")]
        self.assertEqual(expected, [path.name for path in balance.chapter_files()])

    def test_dynamic_chapter_lookup_requires_one_match(self):
        spec = importlib.util.spec_from_file_location("decision_questions", BUILD / "test-decision-questions.py")
        decisions = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(decisions)
        for chapter in range(1, 16):
            with self.subTest(chapter=chapter):
                self.assertIn(decisions.chapter_path(chapter).name, EXPECTED)
        with patch.object(decisions, "MANUSCRIPT") as manuscript:
            for matches in ([], [Path("one"), Path("two")]):
                manuscript.glob.return_value = matches
                with self.assertRaises(ValueError):
                    decisions.chapter_path(1)


if __name__ == "__main__":
    unittest.main()