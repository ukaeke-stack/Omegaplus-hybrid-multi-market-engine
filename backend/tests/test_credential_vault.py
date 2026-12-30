import base64
import json
import os
import tempfile
import unittest
from pathlib import Path

from app.credentials import (
    BackendCredentialVault,
    mask_key,
    redact_secret,
    validate_api_key_format,
)


class _TestXorCipher:
    """Deterministic test cipher (used only in unit tests when cryptography isn't installed)."""

    def __init__(self, key_byte: int = 0x5A):
        self._k = key_byte

    def encrypt(self, data: bytes) -> bytes:
        return base64.urlsafe_b64encode(bytes(b ^ self._k for b in data))

    def decrypt(self, token: bytes) -> bytes:
        raw = base64.urlsafe_b64decode(token)
        return bytes(b ^ self._k for b in raw)


class TestBackendCredentialVault(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.store_path = Path(self.tmp.name) / "vault.json"
        self.old_env_key = os.environ.pop("API_FOOTBALL_KEY", None)

    def tearDown(self):
        if self.old_env_key is not None:
            os.environ["API_FOOTBALL_KEY"] = self.old_env_key
        self.tmp.cleanup()

    def test_encrypt_decrypt_roundtrip_and_no_plaintext_on_disk(self):
        secret = "af_live_secret_9876543210XYZ"
        vault = BackendCredentialVault(store_path=self.store_path, cipher=_TestXorCipher())

        status = vault.save_credential(secret)
        self.assertTrue(status.configured)
        self.assertEqual(status.masked_preview, "••••••••0XYZ")

        # Status dictionary must never echo plaintext key.
        status_json = json.dumps(status.to_public_dict())
        self.assertNotIn(secret, status_json)

        # Persisted file must never contain plaintext key.
        disk_text = self.store_path.read_text(encoding="utf-8")
        self.assertNotIn(secret, disk_text)

        # Reloading from disk decrypts correctly for outbound proxy use.
        reloaded = BackendCredentialVault(store_path=self.store_path, cipher=_TestXorCipher())
        self.assertEqual(reloaded.get_decrypted_key(), secret)

    def test_replace_and_remove_credential(self):
        vault = BackendCredentialVault(store_path=self.store_path, cipher=_TestXorCipher())
        vault.save_credential("first_secret_key_1111")
        status2 = vault.save_credential("second_secret_key_2222")
        self.assertEqual(status2.masked_preview, "••••••••2222")
        self.assertEqual(vault.get_decrypted_key(), "second_secret_key_2222")

        removed = vault.remove_credential()
        self.assertTrue(removed)
        self.assertIsNone(vault.get_decrypted_key())
        self.assertFalse(vault.get_status().configured)

    def test_reject_invalid_key_format(self):
        vault = BackendCredentialVault(store_path=self.store_path, cipher=_TestXorCipher())
        with self.assertRaises(ValueError):
            vault.save_credential("short")
        with self.assertRaises(ValueError):
            vault.save_credential("has space inside key")
        ok, _ = validate_api_key_format("valid_key_123456")
        self.assertTrue(ok)

    def test_requires_cipher_for_encryption(self):
        vault = BackendCredentialVault(store_path=self.store_path, cipher=None)
        vault.cipher = None
        with self.assertRaises(RuntimeError):
            vault.save_credential("valid_secret_key_9999")

    def test_secret_redaction_in_telemetry(self):
        secret = "secret_token_abcdef99"
        vault = BackendCredentialVault(store_path=self.store_path, cipher=_TestXorCipher())
        vault.save_credential(secret)
        status = vault.update_test_telemetry(
            success=False,
            error_message=f"Upstream rejected header {secret} with HTTP 401",
            secret_to_redact=secret,
        )
        self.assertIsNotNone(status.last_failure_iso)
        self.assertNotIn(secret, status.last_error_redacted or "")
        self.assertIn("[REDACTED]", status.last_error_redacted or "")
        self.assertEqual(redact_secret(f"err {secret}", secret), "err [REDACTED]")
        self.assertEqual(mask_key(secret), "••••••••ef99")


if __name__ == "__main__":
    unittest.main()
