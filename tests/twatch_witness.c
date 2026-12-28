// Witness-page test (host aarch64): a page mapped PROT_READ must (a) fault on a normal
// store (SIGSEGV, like the twatch page) and (b) still accept a write through
// /proc/self/mem pwrite, which bypasses the page protection - the mechanism the
// twatch fault emulation relies on.
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
#include <sys/mman.h>
#include <sys/wait.h>
#include <fcntl.h>
#include <signal.h>

int main(void) {
    long ps = sysconf(_SC_PAGESIZE);
    unsigned char *addr = mmap(NULL, (size_t)ps, PROT_READ | PROT_WRITE,
                               MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (addr == MAP_FAILED) { fprintf(stderr, "mmap failed\n"); return 1; }
    if (mprotect(addr, (size_t)ps, PROT_READ)) { fprintf(stderr, "mprotect failed\n"); return 1; }
    int fd = open("/proc/self/mem", O_RDWR);
    if (fd < 0) { fprintf(stderr, "open /proc/self/mem failed\n"); return 1; }
    unsigned char val = 0xA5;
    ssize_t w = pwrite(fd, &val, 1, (off_t)addr);
    if (w != 1) { fprintf(stderr, "pwrite failed\n"); return 1; }
    unsigned char back = 0;
    if (pread(fd, &back, 1, (off_t)addr) != 1 || back != val) {
        fprintf(stderr, "value mismatch\n"); return 1;
    }
    printf("PWRITE_OK %02x\n", back);
    pid_t pid = fork();
    if (pid == 0) {
        ((volatile int *)addr)[0] = 1;  // must fault on the PROT_READ page
        printf("NOFAULT\n");
        _exit(0);
    }
    int st = 0;
    waitpid(pid, &st, 0);
    if (!WIFSIGNALED(st) || WTERMSIG(st) != SIGSEGV) {
        fprintf(stderr, "expected SIGSEGV in child\n"); return 1;
    }
    printf("FAULT_SIGSEGV\n");
    return 0;
}
