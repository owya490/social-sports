import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import wallet_secrets as wallet


class WalletSecretsTest(unittest.TestCase):
    def test_only_endpoint_receives_password_and_outputs_contain_no_values(self):
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder) / "output"
            env = {
                "GITHUB_OUTPUT": str(output),
                wallet.CERT: "encrypted-export",
                wallet.PASSWORD: "password with $ and quotes'",
                wallet.SIGNING: "x" * 44,
            }
            with patch.dict(os.environ, env, clear=True), patch.object(
                wallet, "sync_version", side_effect=["1", "2", "3"]
            ) as sync:
                wallet.configure("dev")
            self.assertEqual(output.read_text().splitlines(), [
                f"endpoint={wallet.CERT}={wallet.CERT}:1,{wallet.SIGNING}={wallet.SIGNING}:2,"
                f"{wallet.PASSWORD}={wallet.PASSWORD}:3",
                f"email={wallet.CERT}={wallet.CERT}:1,{wallet.SIGNING}={wallet.SIGNING}:2",
            ])
            for call in sync.call_args_list:
                self.assertEqual(call.args[0], "socialsports-44162")

    def test_missing_values_fail_before_cloud_writes(self):
        with patch.dict(os.environ, {}, clear=True), patch.object(wallet, "gcloud") as cloud:
            with self.assertRaises(ValueError):
                wallet.configure("prod")
            cloud.assert_not_called()

    def test_reuses_unchanged_secret(self):
        with patch.object(wallet, "gcloud", side_effect=[
            b"projects/1/secrets/key", b"projects/1/secrets/key/versions/4\tENABLED", b"same"
        ]):
            self.assertEqual(wallet.sync_version("project", "key", b"same"), "4")

    def test_creates_or_rotates_using_stdin(self):
        for responses in ([b"", b"", b""], [b"key", b"4 ENABLED", b"old"]):
            with patch.object(wallet, "gcloud", side_effect=[*responses, b"versions/5"]) as cloud:
                self.assertEqual(wallet.sync_version("project", "key", b"new"), "5")
                cloud.assert_called_with("project", "versions", "add", "key", "--data-file=-",
                                         "--format=value(name)", data=b"new")
