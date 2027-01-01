"""Validate Chapter 15 command syntax and local assault safeguards without running a drill."""

import json
import re
import subprocess
import unittest
from pathlib import Path


BOOK = Path(__file__).resolve().parent.parent
CHAPTER = BOOK / "manuscript" / "240-chapter-15.md"
ANSWER_KEY = BOOK / "manuscript" / "260-appendix-b-answer-key.md"
TEXT = CHAPTER.read_text(encoding="utf-8")
BLOCKS = re.findall(r"```\{\.powershell \.numberLines\}\n(.*?)\n```", TEXT, re.DOTALL)
ASSAULTS = ("latencyActive", "exceptionsActive", "killApplicationActive", "memoryActive", "cpuActive")


class ChaosWalkthroughTest(unittest.TestCase):
    def test_powershell_blocks_parse_without_running(self):
        self.assertTrue(BLOCKS)
        parser = (
            "$source = [Console]::In.ReadToEnd(); "
            "$tokens = $null; $errors = $null; "
            "[void][System.Management.Automation.Language.Parser]::ParseInput($source, [ref]$tokens, [ref]$errors); "
            "if ($errors.Count -gt 0) { $errors | ForEach-Object { [Console]::Error.WriteLine($_.Message) }; exit 1 }"
        )
        for index, block in enumerate(BLOCKS, 1):
            with self.subTest(block=index):
                result = subprocess.run(
                    ["pwsh", "-NoLogo", "-NoProfile", "-NonInteractive", "-Command", parser],
                    input=block, text=True, capture_output=True, check=False,
                )
                self.assertEqual(0, result.returncode, result.stderr)

    def test_assault_updates_are_explicit_and_never_target_other_hosts(self):
        commands = "\n".join(BLOCKS)
        endpoints = re.findall(r"http://([^/'\s]+)/actuator/chaosmonkey", commands)
        self.assertTrue(endpoints)
        self.assertTrue(set(endpoints).issubset({"127.0.0.1:8081", "127.0.0.1:8082"}))
        updates = [json.loads(payload) for payload in re.findall(r"@'\n(\{.*?\})\n'@", commands, re.DOTALL)]
        self.assertEqual(4, len(updates))
        for update in updates:
            self.assertTrue(all(name in update for name in ASSAULTS))
            self.assertFalse(any(update[name] for name in ASSAULTS[2:]))
            self.assertFalse(update["latencyActive"] and update["exceptionsActive"])
        self.assertTrue(updates[1]["latencyActive"])
        self.assertTrue(updates[3]["exceptionsActive"])
        self.assertFalse(any(updates[2][name] for name in ASSAULTS))

    def test_questions_have_answers_and_figure_exists(self):
        questions = TEXT.split("## Check Your Intuition", 1)[1].split("## Cleanroom Brief", 1)[0]
        answers = ANSWER_KEY.read_text(encoding="utf-8").split("## Chapter 15:", 1)[1]
        self.assertEqual(6, len(re.findall(r"^\d+\. ", questions, re.MULTILINE)))
        self.assertEqual(6, len(re.findall(r"^\d+\. ", answers, re.MULTILINE)))
        self.assertTrue((BOOK / "figures" / "ch15-experiment-loop.svg").is_file())


if __name__ == "__main__":
    unittest.main()