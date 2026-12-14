#include "cia3ds_keys.h"

#include <stdlib.h>

#include <mbedtls/chacha20.h>
#include <mbedtls/platform_util.h>

#ifdef __ANDROID__
#include <android/log.h>
#define CIA3DS_KEYS_FAIL(...) __android_log_print(ANDROID_LOG_FATAL, "cia3ds-keys", __VA_ARGS__)
#else
#include <stdio.h>
#define CIA3DS_KEYS_FAIL(...) (fprintf(stderr, __VA_ARGS__), fputc('\n', stderr))
#endif

/* generated at configure time by tools/cia3ds_keys.py seal: the sealed table and the key and nonce that open it */
#include "cia3ds_key_blob.h"

#define CIA3DS_KEY_BYTES 16

_Static_assert(sizeof(cia3ds_sealed_keys) == CIA3DS_KEY_COUNT * CIA3DS_KEY_BYTES, "sealed table size");

static uint8_t keys[CIA3DS_KEY_COUNT][CIA3DS_KEY_BYTES];
static int keys_open;

void cia3ds_keys_open(void)
{
    if (mbedtls_chacha20_crypt(cia3ds_seal_key, cia3ds_seal_nonce, 0, sizeof(keys), cia3ds_sealed_keys, &keys[0][0]) != 0) {
        CIA3DS_KEYS_FAIL("the key table can't be opened");
        abort();
    }
    keys_open = 1;
}

void cia3ds_keys_close(void)
{
    mbedtls_platform_zeroize(keys, sizeof(keys));
    keys_open = 0;
}

const uint8_t *cia3ds_key(size_t index)
{
    if (!keys_open || index >= CIA3DS_KEY_COUNT) {
        CIA3DS_KEYS_FAIL("key %zu read %s", index, keys_open ? "outside the table" : "with the table closed");
        abort();
    }
    return keys[index];
}
