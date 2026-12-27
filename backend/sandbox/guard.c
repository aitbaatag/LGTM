// Separate profiles for trusted compilers and untrusted native runtimes.
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/landlock.h>
#include <seccomp.h>
#include <string.h>
#include <sys/resource.h>
#include <sched.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/prctl.h>
#include <sys/syscall.h>
#include <unistd.h>

/* Debian 12 headers predate ABI 3. The runtime ABI is checked below. */
#ifndef LANDLOCK_ACCESS_FS_TRUNCATE
#define LANDLOCK_ACCESS_FS_TRUNCATE (1ULL << 14)
#endif


#if defined(__aarch64__)
#define ARCH AUDIT_ARCH_AARCH64
#define LIBDIR "/usr/lib/aarch64-linux-gnu"
#elif defined(__x86_64__)
#define ARCH AUDIT_ARCH_X86_64
#define LIBDIR "/usr/lib/x86_64-linux-gnu"
#else
#error Unsupported architecture
#endif

static void fail(const char *operation) {
    perror(operation);
    exit(125);
}

static void allow(int rules, const char *path, __u64 rights) {
    struct landlock_path_beneath_attr rule = {
        .allowed_access = rights,
        .parent_fd = open(path, O_PATH | O_CLOEXEC)
    };
    if (rule.parent_fd < 0 ||
        syscall(SYS_landlock_add_rule, rules, LANDLOCK_RULE_PATH_BENEATH, &rule, 0))
        fail(path);
    close(rule.parent_fd);
}

static void restrict_files(const char *language, int compile, const char *exe) {
    if (syscall(SYS_landlock_create_ruleset, NULL, 0, LANDLOCK_CREATE_RULESET_VERSION) < 3) {
        fputs("Compiler requires Landlock ABI 3 or newer\n", stderr);
        exit(125);
    }
    const __u64 read = LANDLOCK_ACCESS_FS_READ_FILE | LANDLOCK_ACCESS_FS_READ_DIR;
    const __u64 work = read | LANDLOCK_ACCESS_FS_WRITE_FILE | LANDLOCK_ACCESS_FS_TRUNCATE |
        LANDLOCK_ACCESS_FS_MAKE_REG | LANDLOCK_ACCESS_FS_MAKE_DIR |
        LANDLOCK_ACCESS_FS_REMOVE_FILE | LANDLOCK_ACCESS_FS_REMOVE_DIR;
    struct landlock_ruleset_attr policy = {
        .handled_access_fs = work | LANDLOCK_ACCESS_FS_EXECUTE | LANDLOCK_ACCESS_FS_REFER |
            LANDLOCK_ACCESS_FS_MAKE_CHAR | LANDLOCK_ACCESS_FS_MAKE_BLOCK |
            LANDLOCK_ACCESS_FS_MAKE_FIFO | LANDLOCK_ACCESS_FS_MAKE_SOCK |
            LANDLOCK_ACCESS_FS_MAKE_SYM
    };
    int rules = syscall(SYS_landlock_create_ruleset, &policy, sizeof(policy), 0);
    if (rules < 0) fail("create ruleset");
    allow(rules, ".", compile ? work | LANDLOCK_ACCESS_FS_REFER : read);
    allow(rules, LIBDIR, read | LANDLOCK_ACCESS_FS_EXECUTE);
    allow(rules, exe, LANDLOCK_ACCESS_FS_READ_FILE | LANDLOCK_ACCESS_FS_EXECUTE);
    allow(rules, "/dev/null", LANDLOCK_ACCESS_FS_READ_FILE | LANDLOCK_ACCESS_FS_WRITE_FILE);
    allow(rules, "/dev/urandom", LANDLOCK_ACCESS_FS_READ_FILE);
    if (!strcmp(language, "java")) {
        allow(rules, "/opt/java17", read);
        allow(rules, "/etc/java-17-openjdk", read);
    } else if (!strcmp(language, "python")) {
        allow(rules, "/usr/lib/python3.11", read);
    } else if (!strcmp(language, "go")) {
        allow(rules, "/usr/local/go", read | LANDLOCK_ACCESS_FS_EXECUTE);
    } else if (!strcmp(language, "c")) {
        allow(rules, "/usr/lib/llvm-14", read | LANDLOCK_ACCESS_FS_EXECUTE);
        allow(rules, "/usr/lib/wasm32-wasi", read);
        allow(rules, "/usr/include/wasm32-wasi", read);
    }
    if (syscall(SYS_landlock_restrict_self, rules, 0)) fail("restrict files");
    close(rules);
}

static void restrict_runtime(int java) {
    // Default deny. No sockets, process creation, ptrace, signal delivery to the
    // supervisor, or filesystem mutation. Landlock checks openat and execve paths.
    const char *calls[] = {
        "read","readv","pread64","write","writev","close","openat","open","access","faccessat",
        "faccessat2","fstat","stat","statx","newfstatat","lstat","lseek","getdents64","getcwd",
        "readlink","readlinkat","fcntl","dup","dup2","dup3","ioctl","fstatfs","statfs",
        "mmap","munmap","mprotect","mremap","madvise","brk","futex","futex_waitv","set_robust_list",
        "get_robust_list","set_tid_address","arch_prctl","rseq","sched_getaffinity","sched_yield",
        "getpid","getppid","gettid","getuid","getgid","geteuid","getegid","getgroups","getcpu",
        "getrandom","gettimeofday","time","clock_gettime","clock_getres","clock_nanosleep","nanosleep",
        "rt_sigaction","rt_sigprocmask","rt_sigreturn","sigaltstack","rt_sigsuspend","rt_sigtimedwait",
        "exit","exit_group","execve","uname","sysinfo","getrlimit","getrusage","times","prctl",
        "getpriority","sched_getparam","sched_getscheduler","poll","ppoll","select","pselect6",
        "pipe","pipe2","eventfd2","epoll_create1","epoll_ctl","epoll_wait","epoll_pwait","membarrier"
    };
    scmp_filter_ctx filter = seccomp_init(SCMP_ACT_ERRNO(EPERM));
    if (!filter) fail("seccomp init");
    for (size_t i=0; i<sizeof(calls)/sizeof(calls[0]); i++) {


        int nr = seccomp_syscall_resolve_name(calls[i]);
        if (nr >= 0 && seccomp_rule_add(filter, SCMP_ACT_ALLOW, nr, 0)) fail(calls[i]);
    }
    if (seccomp_rule_add(filter, SCMP_ACT_ALLOW, SCMP_SYS(prlimit64), 1,
                         SCMP_A0(SCMP_CMP_EQ, 0))) fail("limits");
    if (java) {
        if (seccomp_rule_add(filter, SCMP_ACT_ERRNO(ENOSYS), SCMP_SYS(clone3), 0) ||
            seccomp_rule_add(filter, SCMP_ACT_ALLOW, SCMP_SYS(clone), 1,
                SCMP_A0(SCMP_CMP_MASKED_EQ, CLONE_THREAD, CLONE_THREAD))) fail("threads");
    }
    if (seccomp_load(filter)) fail("seccomp load");
    seccomp_release(filter);
}

int main(int argc, char **argv) {
    if (argc < 4) return 125;
    int compile = !strcmp(argv[1], "compile");
    int java = !strcmp(argv[2], "java");
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0)) fail("no new privileges");
    restrict_files(argv[2],compile,argv[3]);
    if (!compile) {
        rlim_t bytes = (java ? 512UL : 64UL) << 20;
        struct rlimit limit = {bytes,bytes};
        if (setrlimit(RLIMIT_AS,&limit)) fail("memory");
        restrict_runtime(java);
    }
    execv(argv[3], argv+3);
    fail("exec");
}
