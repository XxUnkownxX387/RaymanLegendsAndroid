"""Per-instruction replacements applied by gen.py (guest address -> function(gen, addr) returning C code).

Rayman Legends (main build c45906eca35a95e6a260b2f369cf07a3): the executable's allocator dereferences a
per-thread TLS free-list head without checking it. The native path already reports those two sites
(runtime/native.c + kernel_tls_check_slot/head); these patches insert the same report-only checks into
the translated C, before each original load, and leave the original load (and any fault it triggers)
intact.
"""
import struct

BUILD_RAYMAN_MAIN = 'c45906eca35a95e6a260b2f369cf07a3'


def _word(gen, a):
    return struct.unpack_from('<I', gen.nso.image, a - gen.base)[0]


def _tls_check_slot(gen, a):
    w = _word(gen, a)
    assert w == 0xf9400268, hex(w)  # ldr x8, [x19]
    return ('{ extern void kernel_tls_check_slot(Cpu *, const char *); '
            'kernel_tls_check_slot(c, "0xa0a150"); '
            'uint64_t ea = c->x[19]; uint64_t v = LD64(ea); c->x[8] = (uint64_t)(v); }'
            f'  /* {a:#x}: ldr x8, [x19] + contrôle TLS (tools/patches.py) */')


def _tls_check_head(gen, a):
    w = _word(gen, a)
    assert w == 0xf9400109, hex(w)  # ldr x9, [x8]
    return ('{ extern void kernel_tls_check_head(Cpu *, const char *); '
            'extern void rt_tls_write_watch(Cpu *); '
            'kernel_tls_check_head(c, "0xa0a158"); '
            'uint64_t ea = c->x[8]; uint64_t v = LD64(ea); c->x[9] = (uint64_t)(v); '
            'rt_tls_write_watch(c); }'
            f'  /* {a:#x}: ldr x9, [x8] + contrôle TLS (tools/patches.py) */')


PATCHES_RAYMAN_1_0_0 = {
    0x7000a0a150: _tls_check_slot,
    0x7000a0a158: _tls_check_head,
}


def patches_for(build_id):
    return dict(PATCHES_RAYMAN_1_0_0) if build_id == BUILD_RAYMAN_MAIN else {}
