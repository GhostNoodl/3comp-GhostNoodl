#!/usr/bin/env python3
"""The AES key table of cia3ds (README "Keys").

No key is in this repository: fetch.py replaces Project_CTR's key literals by indices into one table
(keys/cia3ds_keys.h), and the table's plaintext lives only in a local, git-ignored file.

  extract <cia3ds-android checkout> <key file>
      Writes the key file from an unmodified cia3ds-android checkout (the commit fetch.py pins, whose
      Project_CTR sources still carry the literals), in the order the stripped sources index them.

  strip <cia3ds-android checkout>
      Replaces each of those literals in the checkout by its index in the table. cia3ds.patch then adds
      the includes the replacements need.

  seal <key file> <header>
      Checks the key file against the table's digest, then encrypts it with ChaCha20 under a key and nonce
      drawn fresh from os.urandom, and writes both with the ciphertext as a C header (CMakeLists.txt runs
      this at each configure, into the build folder). The runtime decrypts it (keys/cia3ds_keys.c).
      This is obfuscation: the key ships beside the ciphertext.

Standard library only, so the build needs nothing but Python.
"""
import hashlib
import os
import re
import struct
import sys

KEY_BYTES = 16
CHACHA_KEY_BYTES = 32
CHACHA_NONCE_BYTES = 12

# SHA-256 of the table's bytes in index order, and its entry count: a wrong or stale key file fails the build.
TABLE_SHA256 = "eeab1f093c739b53b720ca558e252ecd873e3f8f765665a7128e9418bb28edad"
TABLE_ENTRIES = 134

# The files with key literals, relative to Project_CTR, in table order.
KEYBAG = "ctrtool/src/KeyBag.cpp"
CTR_KEYGEN = "ctrtool/deps/libnintendo-n3ds/src/CtrKeyGenerator.cpp"
MAKEROM_KEYGEN = "makerom/src/aes_keygen.c"
PKI_HEADERS = ["makerom/src/pki/prod.h", "makerom/src/pki/prod_legacy.h", "makerom/src/pki/dev.h", "makerom/src/pki/dev_legacy.h"]
PROJECT_CTR = "native/third_party/Project_CTR"

HEX_BYTE = r"0x[0-9A-Fa-f]{2}"
# a brace list of exactly 16 bytes: an AES key in KeyBag.cpp, or a key generator's constant
KEY_LITERAL = re.compile(r"\{\s*((?:" + HEX_BYTE + r"\s*,\s*){15}" + HEX_BYTE + r")\s*,?\s*\}")
KEYGEN_CONST = re.compile(r"static const uint8_t KEYGEN_CONST\[16\] = (\{[^}]*\});")
# makerom's key arrays: one key, or rows of keys
PKI_ARRAY = re.compile(r"static const unsigned char (\w+)(?:\[(\d+)\])?\[16\]\s*=\s*\{(.*?)\};", re.S)


def literal_bytes(text):
    return bytes(int(b, 16) for b in re.findall(HEX_BYTE, text))


def read_source(ctr_root, rel):
    with open(os.path.join(ctr_root, rel), encoding="utf-8", newline="") as f:
        return f.read()


def sites(ctr_root):
    """Every key literal in Project_CTR, in table order: (file, match span, kind, name, keys)."""
    found = []

    def read(rel):
        return read_source(ctr_root, rel)

    text = read(KEYBAG)
    for m in KEY_LITERAL.finditer(text):
        found.append((KEYBAG, m.span(), "keybag", None, [literal_bytes(m.group(1))]))
    for rel in (CTR_KEYGEN, MAKEROM_KEYGEN):
        m = KEYGEN_CONST.search(read(rel))
        if not m:
            raise SystemExit(f"{rel}: no KEYGEN_CONST literal")
        found.append((rel, m.span(), "keygen", None, [literal_bytes(m.group(1))]))
    for rel in PKI_HEADERS:
        for m in PKI_ARRAY.finditer(read(rel)):
            rows = int(m.group(2) or 1)
            data = literal_bytes(m.group(3))
            if len(data) != rows * KEY_BYTES:
                raise SystemExit(f"{rel} {m.group(1)}: {len(data)} bytes, expected {rows * KEY_BYTES}")
            found.append((rel, m.span(), "pki2d" if m.group(2) else "pki1d", m.group(1),
                          [data[i:i + KEY_BYTES] for i in range(0, len(data), KEY_BYTES)]))
    if not found:
        raise SystemExit(f"{ctr_root}: no key literals (already stripped?)")
    return found


def table(found):
    return [key for site in found for key in site[4]]


def write_key_file(path, keys):
    with open(path, "w", encoding="ascii", newline="\n") as f:
        f.write("# cia3ds AES key table: index, then 16 bytes in hex. Local only, never committed (README \"Keys\").\n")
        for i, key in enumerate(keys):
            f.write(f"{i} {key.hex()}\n")


def read_key_file(path):
    keys = []
    with open(path, encoding="ascii") as f:
        for number, line in enumerate(f, 1):
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            parts = line.split()
            if len(parts) != 2 or parts[0] != str(len(keys)) or not re.fullmatch(r"[0-9a-fA-F]{32}", parts[1]):
                # the line itself is not shown: it holds a key
                raise SystemExit(f"{path}:{number}: expected '{len(keys)} <32 hex digits>'")
            keys.append(bytes.fromhex(parts[1]))
    return keys


def digest(keys):
    return hashlib.sha256(b"".join(keys)).hexdigest()


# ChaCha20, RFC 8439 section 2.4, matching mbedtls_chacha20_crypt (32-bit block counter starting at 0).
def _rotl(v, n):
    return ((v << n) & 0xFFFFFFFF) | (v >> (32 - n))


def _quarter(s, a, b, c, d):
    s[a] = (s[a] + s[b]) & 0xFFFFFFFF; s[d] = _rotl(s[d] ^ s[a], 16)
    s[c] = (s[c] + s[d]) & 0xFFFFFFFF; s[b] = _rotl(s[b] ^ s[c], 12)
    s[a] = (s[a] + s[b]) & 0xFFFFFFFF; s[d] = _rotl(s[d] ^ s[a], 8)
    s[c] = (s[c] + s[d]) & 0xFFFFFFFF; s[b] = _rotl(s[b] ^ s[c], 7)


def _block(key, counter, nonce):
    state = [0x61707865, 0x3320646E, 0x79622D32, 0x6B206574, *struct.unpack("<8I", key), counter, *struct.unpack("<3I", nonce)]
    s = list(state)
    for _ in range(10):
        _quarter(s, 0, 4, 8, 12); _quarter(s, 1, 5, 9, 13); _quarter(s, 2, 6, 10, 14); _quarter(s, 3, 7, 11, 15)
        _quarter(s, 0, 5, 10, 15); _quarter(s, 1, 6, 11, 12); _quarter(s, 2, 7, 8, 13); _quarter(s, 3, 4, 9, 14)
    return struct.pack("<16I", *((x + y) & 0xFFFFFFFF for x, y in zip(s, state)))


def chacha20(key, nonce, counter, data):
    out = bytearray()
    for i in range(0, len(data), 64):
        stream = _block(key, counter + i // 64, nonce)
        out += bytes(a ^ b for a, b in zip(data[i:i + 64], stream))
    return bytes(out)


def _self_test():
    # RFC 8439 section 2.4.2
    key = bytes(range(32))
    nonce = bytes.fromhex("000000000000004a00000000")
    plain = (b"Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, "
             b"sunscreen would be it.")
    want = "6e2e359a2568f98041ba0728dd0d6981e97e7aec1d4360c20a27afccfd9fae0bf91b65c5524733ab8f593dabcd62b3571639d624e65152ab8f530c359f0861d807ca0dbf500d6a6156a38e088a22b65e52bc514d16ccf806818ce91ab77937365af90bbf74a35be6b40b8eedf2785e42874d"
    if chacha20(key, nonce, 1, plain).hex() != want:
        raise SystemExit("cia3ds_keys.py: ChaCha20 failed its RFC 8439 test vector")


def c_array(name, data):
    rows = ",\n".join("    " + ", ".join(f"0x{b:02x}" for b in data[i:i + 16]) for i in range(0, len(data), 16))
    return f"static const unsigned char {name}[{len(data)}] = {{\n{rows}\n}};\n"


def seal(key_file, header):
    keys = read_key_file(key_file)
    if len(keys) != TABLE_ENTRIES or digest(keys) != TABLE_SHA256:
        raise SystemExit(f"{key_file}: not the cia3ds key table ({len(keys)} entries, expected {TABLE_ENTRIES}, or another digest). "
                         "Delete this folder and run android/cia3ds/fetch.py, which makes both again.")
    _self_test()
    chacha_key, nonce = os.urandom(CHACHA_KEY_BYTES), os.urandom(CHACHA_NONCE_BYTES)
    sealed = chacha20(chacha_key, nonce, 0, b"".join(keys))
    os.makedirs(os.path.dirname(os.path.abspath(header)), exist_ok=True)
    with open(header, "w", encoding="ascii", newline="\n") as f:
        f.write("/* Generated by tools/cia3ds_keys.py seal at configure time; never commit. */\n#pragma once\n")
        f.write(f"#define CIA3DS_KEY_COUNT {len(keys)}\n")
        f.write(c_array("cia3ds_sealed_keys", sealed))
        f.write(c_array("cia3ds_seal_key", chacha_key))
        f.write(c_array("cia3ds_seal_nonce", nonce))


def checkout_sites(checkout):
    """Project_CTR's folder in a cia3ds-android checkout and its key literals, checked against the table's digest."""
    ctr_root = os.path.join(checkout, PROJECT_CTR)
    if not os.path.isfile(os.path.join(ctr_root, KEYBAG)):
        raise SystemExit(f"{checkout}: not a cia3ds-android checkout (no {PROJECT_CTR}/{KEYBAG})")
    found = sites(ctr_root)
    if digest(table(found)) != TABLE_SHA256:
        raise SystemExit(f"{checkout}: its key literals don't make the table the sources index (another commit?)")
    return ctr_root, found


def extract(checkout, key_file):
    write_key_file(key_file, table(checkout_sites(checkout)[1]))


def index_code(kind, name, index):
    """The code that reads table entry index where a literal of this kind stood."""
    if kind == "keybag":
        return f"cia3ds_aes_key({index})"
    if kind == "keygen":
        return f"const uint8_t *KEYGEN_CONST = cia3ds_key({index});"
    if kind == "pki1d":
        return f"#define {name} cia3ds_key({index})"
    return f"#define {name} ((const unsigned char (*)[{KEY_BYTES}])cia3ds_key({index}))"


def strip(checkout):
    ctr_root, found = checkout_sites(checkout)
    edits, index = {}, 0
    for rel, span, kind, name, keys in found:
        edits.setdefault(rel, []).append((span, index_code(kind, name, index)))
        index += len(keys)
    for rel, replacements in edits.items():
        text = read_source(ctr_root, rel)
        for (start, end), code in reversed(replacements):
            text = text[:start] + code + text[end:]
        with open(os.path.join(ctr_root, rel), "w", encoding="utf-8", newline="") as f:
            f.write(text)


def main(argv):
    if len(argv) == 4 and argv[1] == "seal":
        seal(argv[2], argv[3])
    elif len(argv) == 4 and argv[1] == "extract":
        extract(argv[2], argv[3])
    elif len(argv) == 3 and argv[1] == "strip":
        strip(argv[2])
    else:
        raise SystemExit("usage: cia3ds_keys.py seal <key file> <header> | extract <cia3ds-android checkout> <key file>"
                         " | strip <cia3ds-android checkout>")


if __name__ == "__main__":
    main(sys.argv)
