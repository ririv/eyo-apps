#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

static int connect_to_provider(const char *path) {
    struct sockaddr_un address = {.sun_family = AF_UNIX};
    if (strlen(path) >= sizeof(address.sun_path)) {
        errno = ENAMETOOLONG;
        return -1;
    }
    strcpy(address.sun_path, path);
    int connection = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (connection >= 0 && connect(connection, (struct sockaddr *)&address, sizeof(address)) < 0) {
        int connect_error = errno;
        close(connection);
        errno = connect_error;
        return -1;
    }
    return connection;
}

static int receive_wayland_fd(int connection) {
    unsigned char status;
    struct iovec data = {.iov_base = &status, .iov_len = sizeof(status)};
    union {
        struct cmsghdr alignment;
        char bytes[CMSG_SPACE(sizeof(int))];
    } ancillary;
    struct msghdr message = {
        .msg_iov = &data,
        .msg_iovlen = 1,
        .msg_control = ancillary.bytes,
        .msg_controllen = sizeof(ancillary.bytes),
    };
    ssize_t length;
    // FD 仅在这个启动进程中接收，保留到下一次 exec。
    do {
        length = recvmsg(connection, &message, 0);
    } while (length < 0 && errno == EINTR);
    if (length < 0) {
        return -1;
    }
    struct cmsghdr *header = CMSG_FIRSTHDR(&message);
    if (length != sizeof(status) || status != 1 || (message.msg_flags & MSG_CTRUNC) ||
        header == NULL || header->cmsg_level != SOL_SOCKET || header->cmsg_type != SCM_RIGHTS ||
        header->cmsg_len != CMSG_LEN(sizeof(int))) {
        errno = EPROTO;
        return -1;
    }
    int descriptor;
    memcpy(&descriptor, CMSG_DATA(header), sizeof(descriptor));
    return descriptor;
}

int main(int argc, char **argv) {
    if (argc < 3) {
        fprintf(stderr, "provider wayland exec: expected socket path and executable\n");
        return 126;
    }
    int connection = connect_to_provider(argv[1]);
    if (connection < 0) {
        perror("provider wayland exec: connect");
        return 126;
    }
    int descriptor = receive_wayland_fd(connection);
    if (descriptor < 0) {
        perror("provider wayland exec: receive descriptor");
        return 126;
    }
    close(connection);
    char descriptor_text[32];
    snprintf(descriptor_text, sizeof(descriptor_text), "%d", descriptor);
    if (setenv("WAYLAND_SOCKET", descriptor_text, 1) < 0) {
        perror("provider wayland exec: set WAYLAND_SOCKET");
        return 126;
    }
    execv(argv[2], &argv[2]);
    perror("provider wayland exec: execute target");
    return 126;
}
