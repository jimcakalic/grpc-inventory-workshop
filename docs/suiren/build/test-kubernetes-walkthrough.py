"""Check Chapter 14 snippets and Kubernetes patches without a live cluster."""

from __future__ import annotations

import json
import re
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path


BOOK = Path(__file__).resolve().parents[1]
ROOT = BOOK.parents[1]
CHAPTER = BOOK / "manuscript" / "230-chapter-14.md"
PATCHES = BOOK / "examples" / "kubernetes-tls"


def command(*args: str, cwd: Path | None = None, input_text: str | None = None) -> str:
    result = subprocess.run(
        args, cwd=cwd, input=input_text, text=True, capture_output=True, check=False
    )
    if result.returncode:
        raise AssertionError(f"{args[0]} returned {result.returncode}:\n{result.stderr}\n{result.stdout}")
    return result.stdout


def snippets() -> list[str]:
    return re.findall(
        r"^[ \t]*```\{\.powershell[^\n]*\}[ \t]*\r?\n(.*?)^[ \t]*```[ \t]*$",
        CHAPTER.read_text(encoding="utf-8"), re.DOTALL | re.MULTILINE,
    )


class KubernetesWalkthroughTest(unittest.TestCase):
    @unittest.skipUnless(shutil.which("pwsh"), "PowerShell 7 is unavailable")
    def test_powershell_blocks_parse(self) -> None:
        blocks = snippets()
        self.assertGreater(len(blocks), 10)
        parser = r"""
$blocks = [Console]::In.ReadToEnd() | ConvertFrom-Json
foreach ($block in $blocks) {
    $tokens = $null; $errors = $null
    [System.Management.Automation.Language.Parser]::ParseInput($block, [ref]$tokens, [ref]$errors) | Out-Null
    if ($errors.Count) { $errors | ForEach-Object { [Console]::Error.WriteLine($_) }; exit 1 }
}
"""
        command("pwsh", "-NoProfile", "-NonInteractive", "-Command", parser,
                input_text=json.dumps(blocks))

    @unittest.skipUnless(shutil.which("pwsh") and shutil.which("openssl"),
                         "PowerShell 7 or OpenSSL is unavailable")
    def test_certificate_commands_create_expected_identities(self) -> None:
        block = next(block for block in snippets() if "function Invoke-DemoOpenSsl" in block)
        setup = next(block for block in snippets() if "$d = Join-Path" in block)
        with tempfile.TemporaryDirectory(prefix="suiren-cert-test-", dir=BOOK / "build") as tmp:
            output = command("pwsh", "-NoProfile", "-NonInteractive", "-Command",
                             "$ErrorActionPreference='Stop'\n" + setup + "\n" + block, cwd=Path(tmp))
            self.assertIn("registry.crt: OK", output)
            self.assertIn("inventory.crt: OK", output)
            self.assertIn("client.crt: OK", output)

    @unittest.skipUnless(shutil.which("kubectl"), "kubectl is unavailable")
    def test_strategic_patches_merge_with_workshop_manifests(self) -> None:
        with tempfile.TemporaryDirectory(prefix="suiren-kustomize-test-", dir=BOOK / "build") as tmp:
            directory = Path(tmp)
            for name in ("01-registry.yaml", "02-servers.yaml", "03-client.yaml"):
                shutil.copy(ROOT / "k8s" / name, directory / name)
            for patch in PATCHES.glob("*-patch.yaml"):
                shutil.copy(patch, directory / patch.name)
            (directory / "kustomization.yaml").write_text(
                "resources:\n- 01-registry.yaml\n- 02-servers.yaml\n- 03-client.yaml\n"
                "patches:\n- path: registry-patch.yaml\n  target:\n    kind: Deployment\n    name: grpc-registry\n"
                "- path: server-patch.yaml\n  target:\n    kind: StatefulSet\n    name: inventory-server\n"
                "- path: client-patch.yaml\n  target:\n    kind: Deployment\n    name: inventory-client\n",
                encoding="utf-8",
            )
            rendered = command("kubectl", "kustomize", str(directory))
            for expected in ("suiren-registry-tls", "suiren-shard-tls", "suiren-client-tls",
                             "GRPC_REGISTRY_HOST", "GRPC_INVENTORY_SHARD_ID",
                             "GRPC_TLS_SERVER_CERTIFICATE_CHAIN", "GRPC_TLS_MUTUAL_TLS"):
                self.assertIn(expected, rendered)
            self.assertEqual(2, rendered.count("name: SPRING_APPLICATION_JSON"))
            self.assertEqual(3, rendered.count("name: SPRING_PROFILES_ACTIVE"))


if __name__ == "__main__":
    unittest.main()