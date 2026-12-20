/*
 * 简改 root 内存引擎（mematol）
 * 静态 aarch64 ELF，仅依赖 /proc 与 libc，由 APK 通过 su 调用。
 *
 * 命令：
 *   scan   <pid> <i32|f32|i64|f64> <value> <state>
 *   refine <pid> <type> <eq|big|small|change|same> <value> <state>
 *   show   <pid> <type> <state> <offset> <limit>
 *   write  <pid> <type> <addrHex> <value>
 *   hold   <pid> <type> <addrHex> <value> <parentPid>
 *   version
 */

#include <stdio.h>
#include <stdlib.h>
#include <stdio_ext.h>

#define MAX_ENT 2000000
#define BUF_SZ 1048576
#define HDR_SZ 16
#define REC_SZ 16

typedef struct {
    unsigned long addr;
    unsigned long bits;
} Ent;

static Ent ents[MAX_ENT];
static unsigned char iobuf[BUF_SZ + 16];
static unsigned char piece[16];

static int hexval(char c) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

static int type_from_name(const char *s) {
    if (!s) return -1;
    if (s[0] == 'i' && s[1] == '3' && s[2] == '2' && s[3] == 0) return 0;
    if (s[0] == 'f' && s[1] == '3' && s[2] == '2' && s[3] == 0) return 1;
    if (s[0] == 'i' && s[1] == '6' && s[2] == '4' && s[3] == 0) return 2;
    if (s[0] == 'f' && s[1] == '6' && s[2] == '4' && s[3] == 0) return 3;
    if (s[0] == 'i' && s[1] == '8' && s[2] == 0) return 4;
    if (s[0] == 'i' && s[1] == '1' && s[2] == '6' && s[3] == 0) return 5;
    return -1;
}

static int type_size(int t) {
    if (t == 4) return 1;
    if (t == 5) return 2;
    if (t >= 2) return 8;
    return 4;
}

static unsigned long mask_bits(int type, unsigned long v) {
    if (type == 4) return v & 0xffUL;
    if (type == 5) return v & 0xffffUL;
    if (type == 0 || type == 1) return v & 0xffffffffUL;
    return v;
}

static unsigned long bits_from_bytes(const unsigned char *b, int sz) {
    unsigned long v = 0;
    for (int i = sz - 1; i >= 0; i--) {
        v = (v << 8) | (unsigned long)b[i];
    }
    return v;
}

static void bytes_from_bits(unsigned char *b, unsigned long v, int sz) {
    for (int i = 0; i < sz; i++) {
        b[i] = (unsigned char)(v & 0xff);
        v >>= 8;
    }
}

static unsigned long parse_u(const char *s, int *ok) {
    unsigned long v = 0;
    int neg = 0;
    int i = 0;
    int base = 10;
    *ok = 0;
    if (!s) return 0;
    if (s[0] == '-') {
        neg = 1;
        i++;
    } else if (s[0] == '+') {
        i++;
    }
    if (s[i] == '0' && (s[i + 1] == 'x' || s[i + 1] == 'X')) {
        base = 16;
        i += 2;
    }
    int any = 0;
    for (; s[i]; i++) {
        int d = hexval(s[i]);
        if (d < 0 || d >= base) break;
        v = v * (unsigned long)base + (unsigned long)d;
        any = 1;
    }
    if (!any) return 0;
    if (neg) v = (unsigned long)(-((long int)v));
    *ok = 1;
    return v;
}

static unsigned long parse_addr(const char *s, int *ok) {
    unsigned long v = 0;
    int any = 0;
    *ok = 0;
    if (!s) return 0;
    if (s[0] == '0' && (s[1] == 'x' || s[1] == 'X')) s += 2;
    for (; *s; s++) {
        int d = hexval(*s);
        if (d < 0) break;
        v = (v << 4) | (unsigned long)d;
        any = 1;
    }
    *ok = any;
    return v;
}

static unsigned long value_bits(int type, const char *s, int *ok) {
    *ok = 0;
    if (type == 0 || type == 2 || type == 4 || type == 5) {
        return parse_u(s, ok);
    }
    double d = atof(s);
    if (type == 1) {
        float f = (float)d;
        unsigned int u = 0;
        for (int i = 0; i < 4; i++) {
            ((unsigned char *)&u)[i] = ((unsigned char *)&f)[i];
        }
        *ok = 1;
        return (unsigned long)u;
    }
    unsigned long u = 0;
    for (int i = 0; i < 8; i++) {
        ((unsigned char *)&u)[i] = ((unsigned char *)&d)[i];
    }
    *ok = 1;
    return u;
}

static double bits_to_double(int type, unsigned long bits) {
    if (type == 1) {
        float f = 0;
        unsigned int u = (unsigned int)bits;
        for (int i = 0; i < 4; i++) {
            ((unsigned char *)&f)[i] = ((unsigned char *)&u)[i];
        }
        return (double)f;
    }
    double d = 0;
    unsigned long u = bits;
    for (int i = 0; i < 8; i++) {
        ((unsigned char *)&d)[i] = ((unsigned char *)&u)[i];
    }
    return d;
}

static long int signed_value(int type, unsigned long bits) {
    if (type == 0) return (long int)(int)(unsigned int)(bits & 0xffffffffUL);
    if (type == 2) return (long int)bits;
    if (type == 4) {
        int v = (int)(bits & 0xffUL);
        if (v & 0x80) v -= 0x100;
        return (long int)v;
    }
    if (type == 5) {
        int v = (int)(bits & 0xffffUL);
        if (v & 0x8000) v -= 0x10000;
        return (long int)v;
    }
    return (long int)bits;
}

static void print_value(int type, unsigned long bits) {
    if (type == 0 || type == 2) printf("%ld", signed_value(type, bits));
    else if (type == 4 || type == 5) printf("%ld", signed_value(type, bits));
    else if (type == 1) printf("%.4f", bits_to_double(1, bits));
    else printf("%.4f", bits_to_double(3, bits));
}

static int parse_map_line(const char *line, unsigned long *start, unsigned long *end) {
    const char *p = line;
    unsigned long v = 0;
    int any = 0;
    while (*p) {
        int d = hexval(*p);
        if (d < 0) break;
        v = (v << 4) | (unsigned long)d;
        p++;
        any = 1;
    }
    if (!any || *p != '-') return 0;
    p++;
    unsigned long e = 0;
    any = 0;
    while (*p) {
        int d = hexval(*p);
        if (d < 0) break;
        e = (e << 4) | (unsigned long)d;
        p++;
        any = 1;
    }
    if (!any) return 0;
    while (*p == ' ') p++;
    if (*p != 'r') return 0;
    if (e <= v) return 0;
    *start = v;
    *end = e;
    return 1;
}

static void hdr_make(unsigned char *h, unsigned int type, unsigned int count) {
    h[0] = 'J'; h[1] = 'G'; h[2] = 'S'; h[3] = '1';
    bytes_from_bits(h + 4, (unsigned long)type, 4);
    bytes_from_bits(h + 8, (unsigned long)count, 4);
    bytes_from_bits(h + 12, 0, 4);
}

static int load_state(const char *path, int *type, int *count) {
    FILE *f = fopen(path, "r");
    if (!f) return 0;
    unsigned char h[HDR_SZ];
    size_t n = fread(h, 1, HDR_SZ, f);
    if (n != HDR_SZ || h[0] != 'J' || h[1] != 'G' || h[2] != 'S' || h[3] != '1') {
        fclose(f);
        return 0;
    }
    int t = (int)bits_from_bytes(h + 4, 4);
    int cnt = (int)bits_from_bytes(h + 8, 4);
    if (t < 0 || t > 5) { fclose(f); return 0; }
    if (cnt < 0) cnt = 0;
    if (cnt > MAX_ENT) cnt = MAX_ENT;
    size_t got = fread(ents, REC_SZ, (size_t)cnt, f);
    fclose(f);
    if (got < 0) got = 0;
    *type = t;
    *count = (int)got;
    return 1;
}

static int save_state(const char *path, int type, int count) {
    FILE *f = fopen(path, "w");
    if (!f) return 0;
    unsigned char h[HDR_SZ];
    hdr_make(h, (unsigned int)type, (unsigned int)count);
    fwrite(h, 1, HDR_SZ, f);
    if (count > 0) fwrite(ents, REC_SZ, (size_t)count, f);
    fclose(f);
    return 1;
}

static int read_bits(FILE *mem, unsigned long addr, int sz, unsigned long *out) {
    if (!mem) return 0;
    if (fseek(mem, (long int)addr, SEEK_SET) < 0) return 0;
    size_t n = fread(piece, 1, (size_t)sz, mem);
    if (n != sz) return 0;
    *out = bits_from_bytes(piece, sz);
    return 1;
}

static int cmp_values(int type, unsigned long a, unsigned long b, int *res) {
    /* res: -1 a<b, 0 equal, 1 a>b。浮点 NaN 返回 0 */
    if (type != 1 && type != 3) {
        long int x = signed_value(type, a);
        long int y = signed_value(type, b);
        *res = x < y ? -1 : (x > y ? 1 : 0);
        return 1;
    }
    double x = bits_to_double(type, a);
    double y = bits_to_double(type, b);
    if (x != x || y != y) return 0;
    *res = x < y ? -1 : (x > y ? 1 : 0);
    return 1;
}

static int cmd_scan(int argc, char **argv) {
    if (argc < 7) { printf("ERR|args\n"); return 1; }
    int pid = atoi(argv[2]);
    int type = type_from_name(argv[3]);
    if (type < 0) { printf("ERR|type\n"); return 1; }
    const char *mode = argv[4];
    int eq = (mode[0] == 'e' && mode[1] == 'q');
    int neq = (mode[0] == 'n' && mode[1] == 'e');
    int big = (mode[0] == 'b' && mode[1] == 'i');
    int small = (mode[0] == 's' && mode[1] == 'm');
    if (!eq && !neq && !big && !small) { printf("ERR|mode\n"); return 1; }
    int ok = 0;
    unsigned long target = mask_bits(type, value_bits(type, argv[5], &ok));
    if (!ok) { printf("ERR|value\n"); return 1; }
    int sz = type_size(type);
    const char *state = argv[6];

    char maps[72];
    char memp[72];
    sprintf(maps, "/proc/%d/maps", pid);
    sprintf(memp, "/proc/%d/mem", pid);

    FILE *mf = fopen(maps, "r");
    if (!mf) { printf("ERR|nomaps|%d\n", pid); return 2; }
    FILE *mem = fopen(memp, "r+");
    if (!mem) { fclose(mf); printf("ERR|nomem|%d\n", pid); return 2; }

    int count = 0;
    int truncated = 0;
    char line[2048];
    while (fgets(line, 2040, mf)) {
        unsigned long start = 0, end = 0;
        if (!parse_map_line(line, &start, &end)) continue;
        unsigned long rem = end - start;
        unsigned long off = start;
        while (rem >= (unsigned long)sz) {
            unsigned long chunk = rem > BUF_SZ ? BUF_SZ : rem;
            if (fseek(mem, (long int)off, SEEK_SET) < 0) break;
            size_t n = fread(iobuf, 1, (size_t)chunk, mem);
            if (n <= 0) break;
            unsigned long first = (unsigned long)((sz - (off % (unsigned long)sz)) % (unsigned long)sz);
            for (unsigned long i = first; i + (unsigned long)sz <= (unsigned long)n; i += (unsigned long)sz) {
                unsigned long bits = bits_from_bytes(iobuf + i, sz);
                unsigned long cmp = mask_bits(type, bits);
                int want = 0;
                if (eq) want = (cmp == target);
                else if (neq) want = (cmp != target);
                else {
                    int r = 0;
                    if (cmp_values(type, cmp, target, &r)) {
                        if (big) want = (r > 0);
                        else if (small) want = (r < 0);
                    }
                }
                if (want) {
                    if (count < MAX_ENT) {
                        ents[count].addr = off + i;
                        ents[count].bits = bits;
                        count++;
                    } else {
                        truncated = 1;
                        goto scan_done;
                    }
                }
            }
            off += (unsigned long)n;
            rem -= (unsigned long)n;
            if ((unsigned long)n < chunk) break;
        }
    }
scan_done:
    fclose(mf);
    fclose(mem);
    if (!save_state(state, type, count)) { printf("ERR|state\n"); return 3; }
    printf("OK|%d|%d\n", count, truncated);
    return 0;
}

static int cmd_refine(int argc, char **argv) {
    if (argc < 7) { printf("ERR|args\n"); return 1; }
    int pid = atoi(argv[2]);
    int type = type_from_name(argv[3]);
    if (type < 0) { printf("ERR|type\n"); return 1; }
    const char *mode = argv[4];
    int eq = (mode[0] == 'e' && mode[1] == 'q');
    int neq = (mode[0] == 'n' && mode[1] == 'e');
    int big = (mode[0] == 'b' && mode[1] == 'i');
    int small = (mode[0] == 's' && mode[1] == 'm');
    int inc = (mode[0] == 'i' && mode[1] == 'n');
    int dec = (mode[0] == 'd' && mode[1] == 'e');
    int change = (mode[0] == 'c' && mode[1] == 'h');
    int same = (mode[0] == 's' && mode[1] == 'a');
    if (!eq && !neq && !big && !small && !inc && !dec && !change && !same) {
        printf("ERR|mode\n");
        return 1;
    }
    int need_target = eq || neq || big || small;

    unsigned long target = 0;
    int ok = 0;
    if (need_target) {
        target = mask_bits(type, value_bits(type, argv[5], &ok));
        if (!ok) { printf("ERR|value\n"); return 1; }
    }

    int ftype = 0, cnt = 0;
    if (!load_state(argv[6], &ftype, &cnt)) { printf("ERR|state\n"); return 2; }
    if (ftype != type) { printf("ERR|typematch\n"); return 2; }
    int sz = type_size(type);

    char memp[72];
    sprintf(memp, "/proc/%d/mem", pid);
    FILE *mem = fopen(memp, "r+");
    if (!mem) { printf("ERR|nomem|%d\n", pid); return 2; }

    int out = 0;
    for (int i = 0; i < cnt; i++) {
        unsigned long old = mask_bits(type, ents[i].bits);
        unsigned long cur = ents[i].bits;
        if (!read_bits(mem, ents[i].addr, sz, &cur)) continue;
        unsigned long c = mask_bits(type, cur);
        int keep = 0;
        if (eq) {
            keep = (c == target);
        } else if (neq) {
            keep = (c != target);
        } else if (change) {
            keep = (c != old);
        } else if (same) {
            keep = (c == old);
        } else {
            int r = 0;
            unsigned long against = (big || small) ? target : old;
            if (cmp_values(type, c, against, &r)) {
                if (big) keep = (r > 0);
                else if (small) keep = (r < 0);
                else if (inc) keep = (r > 0);
                else if (dec) keep = (r < 0);
            }
        }
        if (keep) {
            ents[out].addr = ents[i].addr;
            ents[out].bits = cur;
            out++;
        }
    }
    fclose(mem);
    if (!save_state(argv[6], type, out)) { printf("ERR|state\n"); return 3; }
    printf("OK|%d\n", out);
    return 0;
}

static int cmd_show(int argc, char **argv) {
    if (argc < 7) { printf("ERR|args\n"); return 1; }
    int pid = atoi(argv[2]);
    int type = type_from_name(argv[3]);
    if (type < 0) { printf("ERR|type\n"); return 1; }
    int off = atoi(argv[5]);
    int lim = atoi(argv[6]);
    if (off < 0) off = 0;
    if (lim <= 0) lim = 50;

    int ftype = 0, cnt = 0;
    if (!load_state(argv[4], &ftype, &cnt)) { printf("ERR|state\n"); return 2; }
    if (ftype != type) { printf("ERR|typematch\n"); return 2; }

    char memp[72];
    sprintf(memp, "/proc/%d/mem", pid);
    FILE *mem = fopen(memp, "r+");

    printf("CNT|%d\n", cnt);
    int end = off + lim;
    if (end > cnt) end = cnt;
    for (int i = off; i < end; i++) {
        unsigned long cur = ents[i].bits;
        if (mem) read_bits(mem, ents[i].addr, type_size(type), &cur);
        printf("R|%d|%lx|", i, ents[i].addr);
        print_value(type, cur);
        printf("\n");
    }
    if (mem) fclose(mem);
    return 0;
}

static int cmd_write(int argc, char **argv) {
    if (argc < 6) { printf("ERR|args\n"); return 1; }
    int pid = atoi(argv[2]);
    int type = type_from_name(argv[3]);
    if (type < 0) { printf("ERR|type\n"); return 1; }
    int ok = 0;
    unsigned long addr = parse_addr(argv[4], &ok);
    if (!ok) { printf("ERR|addr\n"); return 1; }
    unsigned long val = value_bits(type, argv[5], &ok);
    if (!ok) { printf("ERR|value\n"); return 1; }
    int sz = type_size(type);
    val = mask_bits(type, val);

    char memp[72];
    sprintf(memp, "/proc/%d/mem", pid);
    FILE *mem = fopen(memp, "r+");
    if (!mem) { printf("ERR|nomem|%d\n", pid); return 2; }

    unsigned long old = 0;
    read_bits(mem, addr, sz, &old);
    bytes_from_bits(piece, val, sz);
    if (fseek(mem, (long int)addr, SEEK_SET) < 0) { fclose(mem); printf("ERR|seek\n"); return 2; }
    size_t n = fwrite(piece, 1, (size_t)sz, mem);
    if (n != sz) { fclose(mem); printf("ERR|write|%ld\n", (long)n); return 2; }

    unsigned long now = 0;
    read_bits(mem, addr, sz, &now);
    fclose(mem);
    printf("OK|");
    print_value(type, old);
    printf("|");
    print_value(type, now);
    printf("\n");
    return 0;
}

static int cmd_hold(int argc, char **argv) {
    if (argc < 7) return 1;
    int pid = atoi(argv[2]);
    int type = type_from_name(argv[3]);
    if (type < 0) return 1;
    int ok = 0;
    unsigned long addr = parse_addr(argv[4], &ok);
    if (!ok) return 1;
    unsigned long val = value_bits(type, argv[5], &ok);
    if (!ok) return 1;
    int parent = atoi(argv[6]);
    int sz = type_size(type);
    val = mask_bits(type, val);
    bytes_from_bits(piece, val, sz);

    char memp[72];
    char ppath[72];
    sprintf(memp, "/proc/%d/mem", pid);
    sprintf(ppath, "/proc/%d/stat", parent);

    FILE *mem = fopen(memp, "r+");
    if (!mem) return 2;

    for (int guard = 0; guard < 9000; guard++) {
        FILE *pf = fopen(ppath, "r");
        if (!pf) break;
        fclose(pf);
        if (fseek(mem, (long int)addr, SEEK_SET) >= 0) {
            fwrite(piece, 1, (size_t)sz, mem);
        }
        usleep(400000);
    }
    fclose(mem);
    return 0;
}

int main(int argc, char **argv) {
    if (argc < 2) {
        printf("简改内存引擎 1.0\n");
        return 1;
    }
    const char *cmd = argv[1];
    if (cmd[0] == 'v') {
        printf("JG-MEMTOL 1.1\n");
        return 0;
    }
    if (cmd[0] == 's' && cmd[1] == 'c') return cmd_scan(argc, argv);
    if (cmd[0] == 'r') return cmd_refine(argc, argv);
    if (cmd[0] == 's' && cmd[1] == 'h') return cmd_show(argc, argv);
    if (cmd[0] == 'w') return cmd_write(argc, argv);
    if (cmd[0] == 'h') return cmd_hold(argc, argv);
    printf("ERR|unknown\n");
    return 1;
}
