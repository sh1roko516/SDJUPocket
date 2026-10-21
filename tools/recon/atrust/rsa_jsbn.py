# SDJU 统一认证非标 RSA 实现（jsbn 16-bit 小端分块 textbook RSA，无 PKCS#1 padding）
# 来源：团队 CAS 逆向结论（_recon/cas/rsa_jsbn.py），此处 vendored 以便仓库自包含。
# 关键参数：MODULUS_HEX（1024-bit，硬编码在 /assets/js/app.*.js 的 lyuapServer 模块）、
#          EXPONENT_HEX=010001、CHUNK=2*highest(digits)=126 bytes、TAG="lyasp"。


import base64, time, json, requests, sys

MODULUS_HEX = "00b5eeb166e069920e80bebd1fea4829d3d1f3216f2aabe79b6c47a3c18dcee5fd22c2e7ac519cab59198ece036dcf289ea8201e2a0b9ded307f8fb704136eaeb670286f5ad44e691005ba9ea5af04ada5367cd724b5a26fdb5120cc95b6431604bd219c6b7d83a6f8f24b43918ea988a76f93c333aa5a20991493d4eb1117e7b1"
EXPONENT_HEX = "010001"
TAG = "lyasp"

def parse_digits(hexstr):
    """jsbn m(): parse hex from the end in 4-char groups into little-endian 16-bit digits"""
    digits = []
    a = len(hexstr)
    while a > 0:
        chunk = hexstr[max(a-4,0):a]
        digits.append(int(chunk, 16))
        a -= 4
    return digits

M_DIGITS = parse_digits(MODULUS_HEX)
N = int(MODULUS_HEX, 16)
E = int(EXPONENT_HEX, 16)

def highest(digits):
    i = len(digits)-1
    while i > 0 and digits[i] == 0:
        i -= 1
    return i

CHUNK = 2 * highest(M_DIGITS)   # 2*h(m)
DIGITS_LEN = len(M_DIGITS)

def to_hex_jsbn(value):
    # u(m): emit digits from high to low, each 4 hex chars
    digs = []
    v = value
    while v > 0:
        digs.append(v & 0xffff)
        v >>= 16
    if not digs:
        digs = [0]
    h = len(digs)-1
    while h > 0 and digs[h] == 0:
        h -= 1
    out = ""
    for i in range(h, -1, -1):
        out += "%04x" % digs[i]
    return out

def jsbn_encrypt(text):
    units = [ord(ch) for ch in text]
    while len(units) % CHUNK != 0:
        units.append(0)
    blocks = []
    for start in range(0, len(units), CHUNK):
        chunk = units[start:start+CHUNK]
        val = 0
        for r in range(CHUNK // 2):
            d = chunk[2*r] + (chunk[2*r+1] << 8)
            val += d << (16*r)
        c = pow(val, E, N)
        blocks.append(to_hex_jsbn(c))
    return " ".join(blocks)

if __name__ == "__main__":
    print("chunk", CHUNK, "digits", DIGITS_LEN, "modbits", N.bit_length())
    t = jsbn_encrypt("dummy_password_for_demo")   # 不要用真实密码做样例
    print("pwd ct len", len(t), t[:40])
    tk = jsbn_encrypt(TAG + str(int(time.time()*1000)))
    print("tok len", len(tk), tk[:40])