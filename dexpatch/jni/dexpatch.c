/*
 * crossbar-dexpatch - turn one void method of a framework jar into "return-void".
 *
 * Used to remove the lock screen on the device itself (no patched Sony/Google files are
 * shipped): KeyguardViewMediator.showLocked() in /system/framework/android.policy.jar.
 *
 *   crossbar-dexpatch <in.jar> <out.jar> <Lpkg/Class;> <method>
 *   exit 0 = patched (out.jar written), 2 = already patched (nothing written), 1 = error
 *
 * The method body becomes return-void followed by nops (the unreachable rest must still be
 * valid bytecode for the verifier); the dex checksum and SHA-1 signature are recomputed and the jar is rewritten (other entries
 * copied as-is). Needs zlib.
 */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <zlib.h>

static uint8_t *jar; static long jar_len;

static uint16_t rd16(const uint8_t *p) { return p[0] | p[1] << 8; }
static uint32_t rd32(const uint8_t *p) { return p[0] | p[1] << 8 | p[2] << 16 | (uint32_t)p[3] << 24; }
static void wr16(uint8_t *p, uint16_t v) { p[0] = v; p[1] = v >> 8; }
static void wr32(uint8_t *p, uint32_t v) { p[0] = v; p[1] = v >> 8; p[2] = v >> 16; p[3] = v >> 24; }

static uint32_t uleb(const uint8_t **pp)
{
    const uint8_t *p = *pp; uint32_t r = 0; int s = 0;
    do { r |= (uint32_t)(*p & 0x7f) << s; s += 7; } while (*p++ & 0x80);
    *pp = p; return r;
}

/* ---------------- SHA-1 (public domain style, compact) ---------------- */
#define ROL(v, n) (((v) << (n)) | ((v) >> (32 - (n))))
static void sha1(const uint8_t *data, size_t len, uint8_t out[20])
{
    uint32_t h[5] = {0x67452301, 0xEFCDAB89, 0x98BADCFE, 0x10325476, 0xC3D2E1F0};
    size_t total = ((len + 8) / 64 + 1) * 64, i;
    uint8_t *m = calloc(total, 1);
    memcpy(m, data, len); m[len] = 0x80;
    uint64_t bits = (uint64_t)len * 8;
    for (i = 0; i < 8; i++) m[total - 1 - i] = bits >> (8 * i);
    for (size_t off = 0; off < total; off += 64) {
        uint32_t w[80], a, b, c, d, e, f, k, t; int j;
        for (j = 0; j < 16; j++) w[j] = m[off+4*j] << 24 | m[off+4*j+1] << 16 | m[off+4*j+2] << 8 | m[off+4*j+3];
        for (j = 16; j < 80; j++) w[j] = ROL(w[j-3] ^ w[j-8] ^ w[j-14] ^ w[j-16], 1);
        a = h[0]; b = h[1]; c = h[2]; d = h[3]; e = h[4];
        for (j = 0; j < 80; j++) {
            if (j < 20) { f = (b & c) | (~b & d); k = 0x5A827999; }
            else if (j < 40) { f = b ^ c ^ d; k = 0x6ED9EBA1; }
            else if (j < 60) { f = (b & c) | (b & d) | (c & d); k = 0x8F1BBCDC; }
            else { f = b ^ c ^ d; k = 0xCA62C1D6; }
            t = ROL(a, 5) + f + e + k + w[j]; e = d; d = c; c = ROL(b, 30); b = a; a = t;
        }
        h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e;
    }
    free(m);
    for (i = 0; i < 5; i++) { out[4*i] = h[i] >> 24; out[4*i+1] = h[i] >> 16; out[4*i+2] = h[i] >> 8; out[4*i+3] = h[i]; }
}

/* ---------------- zip ---------------- */
typedef struct { const uint8_t *cd; const char *name; int name_len; uint16_t method;
                 uint32_t csize, usize, crc, lho; } entry_t;

static int zip_entries(entry_t *e, int max)
{
    long i;
    for (i = jar_len - 22; i >= 0 && rd32(jar + i) != 0x06054b50; i--) ;
    if (i < 0) return -1;
    int n = rd16(jar + i + 10); uint32_t cdo = rd32(jar + i + 16);
    const uint8_t *p = jar + cdo;
    if (n > max) return -1;
    for (int k = 0; k < n; k++) {
        if (rd32(p) != 0x02014b50) return -1;
        e[k].cd = p; e[k].method = rd16(p + 10); e[k].crc = rd32(p + 16);
        e[k].csize = rd32(p + 20); e[k].usize = rd32(p + 24); e[k].name_len = rd16(p + 28);
        e[k].lho = rd32(p + 42); e[k].name = (const char *)p + 46;
        p += 46 + e[k].name_len + rd16(p + 30) + rd16(p + 32);
    }
    return n;
}

static const uint8_t *entry_data(const entry_t *e)
{
    const uint8_t *l = jar + e->lho;
    return l + 30 + rd16(l + 26) + rd16(l + 28);
}

static uint8_t *inflate_entry(const entry_t *e)
{
    uint8_t *out = malloc(e->usize);
    if (e->method == 0) { memcpy(out, entry_data(e), e->usize); return out; }
    z_stream z; memset(&z, 0, sizeof z);
    inflateInit2(&z, -MAX_WBITS);
    z.next_in = (Bytef *)entry_data(e); z.avail_in = e->csize;
    z.next_out = out; z.avail_out = e->usize;
    int r = inflate(&z, Z_FINISH); inflateEnd(&z);
    if (r != Z_STREAM_END) { free(out); return NULL; }
    return out;
}

/* ---------------- dex ---------------- */
static const char *dex_string(const uint8_t *dex, uint32_t idx)
{
    const uint8_t *p = dex + rd32(dex + rd32(dex + 0x3c) + 4 * idx);
    uleb(&p); return (const char *)p;
}

/* returns pointer to the method's code_item, or NULL */
static uint8_t *find_method(uint8_t *dex, const char *cls, const char *meth)
{
    uint32_t type_n = rd32(dex + 0x40), type_off = rd32(dex + 0x44);
    uint32_t meth_off = rd32(dex + 0x5c), cdef_n = rd32(dex + 0x60), cdef_off = rd32(dex + 0x64);
    uint32_t t, c;
    for (t = 0; t < type_n; t++)
        if (!strcmp(dex_string(dex, rd32(dex + type_off + 4 * t)), cls)) break;
    if (t == type_n) return NULL;
    for (c = 0; c < cdef_n; c++) {
        const uint8_t *cd = dex + cdef_off + 32 * c;
        if (rd32(cd) != t) continue;
        uint32_t data = rd32(cd + 24);
        if (!data) return NULL;
        const uint8_t *p = dex + data;
        uint32_t sf = uleb(&p), inf = uleb(&p), dm = uleb(&p), vm = uleb(&p), i, idx = 0;
        for (i = 0; i < 2 * (sf + inf); i++) uleb(&p);
        for (i = 0; i < dm + vm; i++) {
            if (i == dm) idx = 0;
            idx += uleb(&p); uleb(&p); uint32_t code = uleb(&p);
            const uint8_t *mid = dex + meth_off + 8 * idx;
            if (code && !strcmp(dex_string(dex, rd32(mid + 4)), meth)) {
                /* must return void: shorty of the proto starts with 'V' */
                uint32_t proto_off = rd32(dex + 0x4c);
                const uint8_t *proto = dex + proto_off + 12 * rd16(mid + 2);
                if (dex_string(dex, rd32(proto))[0] != 'V') return NULL;
                return dex + code;
            }
        }
    }
    return NULL;
}

int main(int argc, char **argv)
{
    if (argc != 5) { fprintf(stderr, "usage: %s in.jar out.jar Lpkg/Class; method\n", argv[0]); return 1; }
    FILE *f = fopen(argv[1], "rb");
    if (!f) { perror(argv[1]); return 1; }
    fseek(f, 0, SEEK_END); jar_len = ftell(f); fseek(f, 0, SEEK_SET);
    jar = malloc(jar_len);
    if (fread(jar, 1, jar_len, f) != (size_t)jar_len) { fclose(f); return 1; }
    fclose(f);

    entry_t e[64]; int n = zip_entries(e, 64), di = -1, k;
    if (n < 0) { fprintf(stderr, "not a zip\n"); return 1; }
    for (k = 0; k < n; k++) if (e[k].name_len == 11 && !memcmp(e[k].name, "classes.dex", 11)) di = k;
    if (di < 0) { fprintf(stderr, "no classes.dex\n"); return 1; }
    uint8_t *dex = inflate_entry(&e[di]);
    if (!dex || memcmp(dex, "dex\n", 4)) { fprintf(stderr, "bad dex\n"); return 1; }

    uint8_t *code = find_method(dex, argv[3], argv[4]);
    if (!code) { fprintf(stderr, "method %s.%s not found (or not void)\n", argv[3], argv[4]); return 1; }
    uint8_t *insn = code + 16;                 /* code_item header is 16 bytes */
    uint32_t units = rd32(code + 12), u;
    if (rd16(insn) == 0x000e) { printf("already patched\n"); return 2; }
    wr16(insn, 0x000e);                        /* return-void */
    for (u = 1; u < units; u++) wr16(insn + 2 * u, 0x0000);   /* nop */
    uint32_t dlen = e[di].usize;
    sha1(dex + 32, dlen - 32, dex + 12);
    wr32(dex + 8, adler32(adler32(0, NULL, 0), dex + 12, dlen - 12));

    /* deflate the new dex */
    uLong bound = compressBound(dlen) + 64;
    uint8_t *cdex = malloc(bound);
    z_stream z; memset(&z, 0, sizeof z);
    deflateInit2(&z, 9, Z_DEFLATED, -MAX_WBITS, 8, Z_DEFAULT_STRATEGY);
    z.next_in = dex; z.avail_in = dlen; z.next_out = cdex; z.avail_out = bound;
    if (deflate(&z, Z_FINISH) != Z_STREAM_END) { fprintf(stderr, "deflate failed\n"); return 1; }
    uint32_t clen = z.total_out; deflateEnd(&z);
    uint32_t crc = crc32(crc32(0, NULL, 0), dex, dlen);

    /* write new jar: same entries, same order, classes.dex replaced */
    FILE *o = fopen(argv[2], "wb");
    if (!o) { perror(argv[2]); return 1; }
    uint32_t *offs = calloc(n, 4), pos = 0;
    for (k = 0; k < n; k++) {
        uint8_t lh[30] = {0};
        int isdex = k == di;
        uint16_t method = isdex ? 8 : e[k].method;
        uint32_t c = isdex ? crc : e[k].crc, cs = isdex ? clen : e[k].csize, us = isdex ? dlen : e[k].usize;
        wr32(lh, 0x04034b50); wr16(lh + 4, 20); wr16(lh + 6, 0); wr16(lh + 8, method);
        wr16(lh + 10, rd16(e[k].cd + 12)); wr16(lh + 12, rd16(e[k].cd + 14));
        wr32(lh + 14, c); wr32(lh + 18, cs); wr32(lh + 22, us); wr16(lh + 26, e[k].name_len);
        offs[k] = pos;
        fwrite(lh, 1, 30, o); fwrite(e[k].name, 1, e[k].name_len, o);
        fwrite(isdex ? cdex : entry_data(&e[k]), 1, cs, o);
        pos += 30 + e[k].name_len + cs;
    }
    uint32_t cd_start = pos;
    for (k = 0; k < n; k++) {
        uint8_t ch[46] = {0};
        int isdex = k == di;
        wr32(ch, 0x02014b50); wr16(ch + 4, 20); wr16(ch + 6, 20); wr16(ch + 8, 0);
        wr16(ch + 10, isdex ? 8 : e[k].method); wr16(ch + 12, rd16(e[k].cd + 12)); wr16(ch + 14, rd16(e[k].cd + 14));
        wr32(ch + 16, isdex ? crc : e[k].crc); wr32(ch + 20, isdex ? clen : e[k].csize);
        wr32(ch + 24, isdex ? dlen : e[k].usize); wr16(ch + 28, e[k].name_len); wr32(ch + 42, offs[k]);
        fwrite(ch, 1, 46, o); fwrite(e[k].name, 1, e[k].name_len, o);
        pos += 46 + e[k].name_len;
    }
    uint8_t end[22] = {0};
    wr32(end, 0x06054b50); wr16(end + 8, n); wr16(end + 10, n);
    wr32(end + 12, pos - cd_start); wr32(end + 16, cd_start);
    fwrite(end, 1, 22, o);
    if (fclose(o)) { perror(argv[2]); return 1; }
    printf("patched %s.%s\n", argv[3], argv[4]);
    return 0;
}
