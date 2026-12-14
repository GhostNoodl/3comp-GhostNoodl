/*
 * cia3ds's AES key table (README "Keys"). Project_CTR's key literals were replaced by indices into it, so no
 * key is in the sources: the build seals the table from a local file into a generated header, and
 * cia3ds_keys_open decrypts it into memory for one job, which cia3ds_keys_close wipes.
 */
#pragma once

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Decrypts the table into memory. One job at a time: the JNI entry points open it while ctrtool and makerom run. */
void cia3ds_keys_open(void);

/* Wipes the decrypted table. */
void cia3ds_keys_close(void);

/* The 16 bytes of key index. Aborts when the table isn't open or index is outside it: a key read then is a bug. */
const uint8_t *cia3ds_key(size_t index);

#ifdef __cplusplus
}
#endif
