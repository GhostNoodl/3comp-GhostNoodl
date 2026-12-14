# cia3ds

`libcia3ds.so` decrypts game updates (UpdateDecrypt.java, Cia3ds.java). It is the native engine of cia3ds-android,
https://github.com/Hinoaaaaaf212/cia3ds-android (MIT), which wraps Project_CTR's ctrtool and makerom. The sources
carry 3DS keys, so they are not in this repository: `fetch.py` downloads them at a pinned commit and makes
`android/third_party/cia3ds`, which git ignores. build-windows.ps1 runs it for the exalt flavor, so nothing has to be
done by hand; the first build needs git, Python and a connection.

Don't edit `android/third_party/cia3ds`: the next change here replaces it. Our changes to cia3ds-android are:

- `tools/cia3ds_keys.py strip`, which replaces each AES key in the sources by an index into one table,
  `cia3ds_key(n)`, in `ctrtool/src/KeyBag.cpp`, `ctrtool/deps/libnintendo-n3ds/src/CtrKeyGenerator.cpp`,
  `makerom/src/aes_keygen.c` and `makerom/src/pki/*.h`. The RSA keys, certificates and signatures there are left as
  they are.
- `cia3ds.patch`: the includes that needs, the JNI entry points opening and closing the table, and its build step.
  It can't be one ordinary patch with the step above, because the lines that one removes are the keys.
- `keys/`: the table at run time.

To move to another commit of cia3ds-android, change `COMMIT` in `fetch.py`. `cia3ds_keys.py` checks the keys it finds
against the table's SHA-256 and stops when they differ.

## Keys

Decrypting needs the 3DS AES keys. They ship in the APK, but not in plaintext and not in this repository:

- The table's plaintext is `android/third_party/cia3ds/keys.local.txt`, which `fetch.py` takes from the downloaded
  sources (`cia3ds_keys.py extract`). Another file can be given to CMake as `-DCIA3DS_KEY_FILE=<path>`.
- Each CMake configure (each build-windows.ps1 run) seals the table: `cia3ds_keys.py seal` encrypts it with ChaCha20
  under a key and nonce drawn fresh from `os.urandom`, into `<build>/generated/cia3ds_key_blob.h`, never into the
  source tree. Without the key file, or with another one, the configure fails.
- At run time, `cia3ds_keys_open` decrypts the table into memory when a JNI entry point starts (decrypt or preview),
  and `cia3ds_keys_close` wipes it when the entry point returns. Nothing is written to disk or logged.
- ChaCha20 rather than AES-CTR because Python's standard library has no AES: ChaCha20 is short to write in Python
  (checked against RFC 8439's vector at each seal) and mbedtls has it for the runtime.

This is obfuscation, not protection. The key that opens the table ships in the same library, so it stops reading the
keys from the source or finding them with `strings` or a hex search, not a determined reverse engineer. Copies the
tools make while they run (ctrtool's key bag, makerom's key set) are freed when they finish but not wiped.
