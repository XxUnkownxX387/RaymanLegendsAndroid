// R_AARCH64_TLSDESC (1031) resolver, for the descriptor pairs the loader (loader.c) fills in:
// the guest loads the resolver address from the descriptor and branches to it with x0 = &desc.
// TLSDESC calling convention: x0 = &desc; preserve x1-x18, x29, x30; x0 = arg (the TLS slot offset).

    .text
    .global rt_tlsdesc_resolver
    .hidden rt_tlsdesc_resolver

rt_tlsdesc_resolver:
    stp x29, x30, [sp, #-16]!
    mov x29, sp
    stp x1, x2, [sp, #16]
    stp x3, x4, [sp, #32]
    stp x5, x6, [sp, #48]
    stp x7, x8, [sp, #64]
    stp x9, x10, [sp, #80]
    stp x11, x12, [sp, #96]
    stp x13, x14, [sp, #112]
    stp x15, x16, [sp, #128]
    stp x17, x18, [sp, #144]
    ldr x0, [x0, #8]              // x0 = arg (the TLS slot offset)
    ldp x1, x2, [sp, #16]
    ldp x3, x4, [sp, #32]
    ldp x5, x6, [sp, #48]
    ldp x7, x8, [sp, #64]
    ldp x9, x10, [sp, #80]
    ldp x11, x12, [sp, #96]
    ldp x13, x14, [sp, #112]
    ldp x15, x16, [sp, #128]
    ldp x17, x18, [sp, #144]
    ldp x29, x30, [sp], #16
    ret
