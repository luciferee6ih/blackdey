#!/usr/bin/env python3
"""Print SHA-256 of SignatureLock's engine key for the release cert.
Paste the output into SignatureLock.EXPECTED_ENGINE_KEY_FP after any cert change.

Usage: python3 tools/engine_fingerprint.py  [cert-sha256]
"""
import hashlib, sys
ENGINE_TAG = b"Blackdey-eng-v1"            # must match SignatureKey.ENGINE_TAG
DEFAULT_CERT = "BB:0A:4F:E8:DC:12:DD:E8:36:30:18:7E:E7:FC:08:26:AC:E1:B2:46:4C:D3:49:64:49:A8:EA:AB:76:88:7E:ED"
cert = (sys.argv[1] if len(sys.argv) > 1 else DEFAULT_CERT)
cb = bytes.fromhex(cert.replace(":", "").lower())
engine_key = hashlib.sha256(cb + ENGINE_TAG).digest()        # = SignatureKey.engineKey()
fp = hashlib.sha256(engine_key).hexdigest()                  # = SignatureLock fingerprint
print(fp)
