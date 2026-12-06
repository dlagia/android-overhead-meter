#ifndef AOM_RAII_HPP
#define AOM_RAII_HPP

#include <cerrno>
#include <cstddef>
#include <cstdint>
#include <dirent.h>
#include <fcntl.h>
#include <string>
#include <unistd.h>

namespace aom {

// RAII file descriptor guard: guarantees close() on every exit path (zero FD leaks).
class UniqueFd {
public:
    UniqueFd() noexcept : fd_(-1) {}
    explicit UniqueFd(int fd) noexcept : fd_(fd) {}
    ~UniqueFd() noexcept { reset(); }

    UniqueFd(const UniqueFd&) = delete;
    UniqueFd& operator=(const UniqueFd&) = delete;

    UniqueFd(UniqueFd&& other) noexcept : fd_(other.fd_) { other.fd_ = -1; }
    UniqueFd& operator=(UniqueFd&& other) noexcept {
        if (this != &other) {
            reset();
            fd_ = other.fd_;
            other.fd_ = -1;
        }
        return *this;
    }

    int get() const noexcept { return fd_; }
    bool valid() const noexcept { return fd_ >= 0; }

    void reset(int new_fd = -1) noexcept {
        if (fd_ >= 0) {
            // Retry only is unsafe on Linux close() (FD is already released on EINTR).
            (void)::close(fd_);
        }
        fd_ = new_fd;
    }

private:
    int fd_;
};

// RAII DIR* guard: guarantees closedir() on every exit path.
class UniqueDir {
public:
    UniqueDir() noexcept : dir_(nullptr) {}
    explicit UniqueDir(DIR* d) noexcept : dir_(d) {}
    ~UniqueDir() noexcept { reset(); }

    UniqueDir(const UniqueDir&) = delete;
    UniqueDir& operator=(const UniqueDir&) = delete;

    UniqueDir(UniqueDir&& other) noexcept : dir_(other.dir_) { other.dir_ = nullptr; }
    UniqueDir& operator=(UniqueDir&& other) noexcept {
        if (this != &other) {
            reset();
            dir_ = other.dir_;
            other.dir_ = nullptr;
        }
        return *this;
    }

    DIR* get() const noexcept { return dir_; }
    bool valid() const noexcept { return dir_ != nullptr; }

    void reset(DIR* new_dir = nullptr) noexcept {
        if (dir_ != nullptr) {
            (void)::closedir(dir_);
        }
        dir_ = new_dir;
    }

private:
    DIR* dir_;
};

// Bounded file reader for /proc and /sys files. Prevents OOM on unexpectedly huge pseudo-files.
struct ReadResult {
    bool ok = false;
    bool truncated = false;
    int err_no = 0;
    size_t bytes_read = 0;
    std::string content;
};

inline ReadResult read_file_bounded(const char* path, size_t max_bytes = 32u * 1024u * 1024u) {
    ReadResult res;
    if (path == nullptr) {
        res.err_no = EINVAL;
        return res;
    }
    UniqueFd fd(::open(path, O_RDONLY | O_CLOEXEC));
    if (!fd.valid()) {
        res.err_no = errno;
        return res;
    }

    char buf[16384];
    while (res.bytes_read < max_bytes) {
        const size_t remaining = max_bytes - res.bytes_read;
        const size_t chunk = remaining < sizeof(buf) ? remaining : sizeof(buf);
        const ssize_t n = ::read(fd.get(), buf, chunk);
        if (n < 0) {
            if (errno == EINTR) {
                continue;
            }
            res.err_no = errno;
            return res;
        }
        if (n == 0) {
            break;
        }
        res.content.append(buf, static_cast<size_t>(n));
        res.bytes_read += static_cast<size_t>(n);
    }

    if (res.bytes_read >= max_bytes) {
        char probe_byte = 0;
        if (::read(fd.get(), &probe_byte, 1) > 0) {
            res.truncated = true;
        }
    }
    res.ok = true;
    return res;
}

}  // namespace aom

#endif  // AOM_RAII_HPP
