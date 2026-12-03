"""Pure-Python AES-128 block cipher plus CFB128 mode.

Only needed for SNMPv3 authPriv (RFC 3826, usmAesCfb128Protocol). Kept
dependency-free on purpose: the build machine may have nothing but Python.

The S-box is derived from the AES definition (GF(2^8) inverse followed by the
affine transform) instead of being transcribed, which removes a whole class of
typo. `selftest.py` checks this implementation against the `cryptography`
package when that package is importable, and against the FIPS-197 test vector
always.
"""

# ---- GF(2^8) arithmetic -------------------------------------------------


def _xtime(a):
    a <<= 1
    if a & 0x100:
        a = (a ^ 0x1B) & 0xFF
    return a & 0xFF


def _gmul(a, b):
    product = 0
    for _ in range(8):
        if b & 1:
            product ^= a
        a = _xtime(a)
        b >>= 1
    return product


def _build_sbox():
    inverse = [0] * 256
    for a in range(1, 256):
        for b in range(1, 256):
            if _gmul(a, b) == 1:
                inverse[a] = b
                break
    sbox = [0] * 256
    for a in range(256):
        x = inverse[a]
        s = x ^ _rotl8(x, 1) ^ _rotl8(x, 2) ^ _rotl8(x, 3) ^ _rotl8(x, 4) ^ 0x63
        sbox[a] = s & 0xFF
    return sbox


def _rotl8(value, shift):
    return ((value << shift) | (value >> (8 - shift))) & 0xFF


SBOX = _build_sbox()


def _rcon(i):
    """Round constant for round i (1-based)."""
    value = 1
    for _ in range(i - 1):
        value = _gmul(value, 2)
    return value


def _expand_key(key):
    if len(key) != 16:
        raise ValueError("AES-128 needs a 16-byte key")
    words = [list(key[i:i + 4]) for i in range(0, 16, 4)]
    for i in range(4, 44):
        temp = list(words[i - 1])
        if i % 4 == 0:
            temp = temp[1:] + temp[:1]
            temp = [SBOX[b] for b in temp]
            temp[0] ^= _rcon(i // 4)
        words.append([words[i - 4][j] ^ temp[j] for j in range(4)])
    round_keys = []
    for r in range(11):
        block = []
        for w in words[4 * r:4 * r + 4]:
            block.extend(w)
        round_keys.append(block)
    return round_keys


def _add_round_key(state, key):
    return [state[i] ^ key[i] for i in range(16)]


def _shift_rows(state):
    # state is column-major: state[col*4 + row]
    out = [0] * 16
    for col in range(4):
        for row in range(4):
            out[col * 4 + row] = state[((col + row) % 4) * 4 + row]
    return out


def _mix_columns(state):
    out = [0] * 16
    for col in range(4):
        a0, a1, a2, a3 = state[col * 4:col * 4 + 4]
        out[col * 4 + 0] = _gmul(a0, 2) ^ _gmul(a1, 3) ^ a2 ^ a3
        out[col * 4 + 1] = a0 ^ _gmul(a1, 2) ^ _gmul(a2, 3) ^ a3
        out[col * 4 + 2] = a0 ^ a1 ^ _gmul(a2, 2) ^ _gmul(a3, 3)
        out[col * 4 + 3] = _gmul(a0, 3) ^ a1 ^ a2 ^ _gmul(a3, 2)
    return out


def encrypt_block(key_schedule, block):
    if len(block) != 16:
        raise ValueError("AES block must be 16 bytes")
    state = list(block)
    state = _add_round_key(state, key_schedule[0])
    for rnd in range(1, 10):
        state = [SBOX[b] for b in state]
        state = _shift_rows(state)
        state = _mix_columns(state)
        state = _add_round_key(state, key_schedule[rnd])
    state = [SBOX[b] for b in state]
    state = _shift_rows(state)
    state = _add_round_key(state, key_schedule[10])
    return bytes(state)


class AES128:
    def __init__(self, key):
        self._schedule = _expand_key(key)

    def encrypt_block(self, block):
        return encrypt_block(self._schedule, block)


def cfb128_encrypt(key, iv, plaintext):
    """AES-128-CFB with a full 16-byte feedback register (RFC 3826)."""
    cipher = AES128(key)
    if len(iv) != 16:
        raise ValueError("CFB128 needs a 16-byte IV")
    register = iv
    out = bytearray()
    for offset in range(0, len(plaintext), 16):
        chunk = plaintext[offset:offset + 16]
        keystream = cipher.encrypt_block(register)
        enc = bytes(a ^ b for a, b in zip(chunk, keystream))
        out.extend(enc)
        register = enc if len(enc) == 16 else (enc + keystream[len(enc):])
    return bytes(out)


def cfb128_decrypt(key, iv, ciphertext):
    cipher = AES128(key)
    if len(iv) != 16:
        raise ValueError("CFB128 needs a 16-byte IV")
    register = iv
    out = bytearray()
    for offset in range(0, len(ciphertext), 16):
        chunk = ciphertext[offset:offset + 16]
        keystream = cipher.encrypt_block(register)
        out.extend(bytes(a ^ b for a, b in zip(chunk, keystream)))
        register = chunk if len(chunk) == 16 else (chunk + keystream[len(chunk):])
    return bytes(out)
