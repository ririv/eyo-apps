#include <errno.h>
#include <fcntl.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#define COMMAND_SPEC_DIRECTORY_ENV "INFINITY_RUNTIME_COMMAND_SPEC_DIR"
#define MAX_COMMAND_SPEC_BYTES (1024 * 1024)

static void fail(const char *message) {
    fprintf(stderr, "runtime command: %s: %s\n", message, strerror(errno));
    exit(126);
}

static bool is_alias_character(char value) {
    return (value >= 'A' && value <= 'Z') ||
           (value >= 'a' && value <= 'z') ||
           (value >= '0' && value <= '9') || value == '.' || value == '_' ||
           value == '+' || value == '-';
}

static const char *require_alias(const char *argument_zero) {
    const char *separator = strrchr(argument_zero, '/');
    const char *alias = separator == NULL ? argument_zero : separator + 1;
    if (*alias == '\0') {
        errno = EINVAL;
        fail("empty command alias");
    }
    for (const char *cursor = alias; *cursor != '\0'; ++cursor) {
        if (!is_alias_character(*cursor)) {
            errno = EINVAL;
            fail("invalid command alias");
        }
    }
    return alias;
}

static char *read_command_spec(const char *directory, const char *alias, size_t *size_out) {
    int directory_fd = open(directory, O_RDONLY | O_DIRECTORY | O_CLOEXEC);
    if (directory_fd < 0) {
        fail("cannot open command spec directory");
    }
    int spec_fd = openat(directory_fd, alias, O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
    int open_error = errno;
    close(directory_fd);
    if (spec_fd < 0) {
        errno = open_error;
        fail("cannot open command spec");
    }

    struct stat metadata;
    if (fstat(spec_fd, &metadata) != 0) {
        fail("cannot stat command spec");
    }
    if (!S_ISREG(metadata.st_mode) || metadata.st_size <= 0 ||
        metadata.st_size > MAX_COMMAND_SPEC_BYTES) {
        errno = EINVAL;
        fail("invalid command spec size");
    }

    size_t size = (size_t)metadata.st_size;
    char *buffer = malloc(size);
    if (buffer == NULL) {
        fail("cannot allocate command spec buffer");
    }
    size_t offset = 0;
    while (offset < size) {
        ssize_t count = read(spec_fd, buffer + offset, size - offset);
        if (count < 0) {
            if (errno == EINTR) {
                continue;
            }
            fail("cannot read command spec");
        }
        if (count == 0) {
            errno = EIO;
            fail("truncated command spec");
        }
        offset += (size_t)count;
    }
    close(spec_fd);
    if (buffer[size - 1] != '\0' || buffer[0] == '\0') {
        errno = EINVAL;
        fail("invalid command spec encoding");
    }
    *size_out = size;
    return buffer;
}

int main(int argc, char **argv) {
    if (argc < 1 || argv[0] == NULL) {
        errno = EINVAL;
        fail("missing argument zero");
    }
    const char *spec_directory = getenv(COMMAND_SPEC_DIRECTORY_ENV);
    if (spec_directory == NULL || *spec_directory == '\0') {
        errno = EINVAL;
        fail("missing command spec directory environment");
    }
    const char *alias = require_alias(argv[0]);
    size_t spec_size = 0;
    char *spec = read_command_spec(spec_directory, alias, &spec_size);

    size_t spec_argument_count = 0;
    for (size_t index = 0; index < spec_size; ++index) {
        if (spec[index] == '\0') {
            ++spec_argument_count;
        }
    }
    size_t user_argument_count = (size_t)(argc - 1);
    char **dispatch_argv = calloc(
        spec_argument_count + user_argument_count + 1,
        sizeof(char *));
    if (dispatch_argv == NULL) {
        fail("cannot allocate command arguments");
    }

    size_t dispatch_index = 0;
    size_t offset = 0;
    while (offset < spec_size) {
        dispatch_argv[dispatch_index++] = spec + offset;
        offset += strlen(spec + offset) + 1;
    }
    for (int index = 1; index < argc; ++index) {
        dispatch_argv[dispatch_index++] = argv[index];
    }
    dispatch_argv[dispatch_index] = NULL;

    execv(dispatch_argv[0], dispatch_argv);
    fprintf(stderr, "runtime command: cannot execute %s: %s\n", dispatch_argv[0], strerror(errno));
    return 127;
}
