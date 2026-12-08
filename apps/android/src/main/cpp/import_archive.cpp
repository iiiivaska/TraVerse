#include "tv_rec_core.h"
#include <jni.h>
#include <cerrno>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <initializer_list>
#include <strings.h>
#include <unistd.h>

namespace {
struct Entries {
    int directory;
    FILE* names;
    size_t index;
    uint64_t remaining;
};

tv_rec_status_t stage_entry(const tv_rec_zip_entry_info_t* info, const uint8_t* bytes, size_t size, void* context) {
    auto& entries = *static_cast<Entries*>(context);
    const auto length = std::strlen(info->path);
    bool activity = false;
    for (const char* suffix : {".fit", ".gpx", ".tcx", ".fit.gz", ".gpx.gz", ".tcx.gz"}) {
        const auto n = std::strlen(suffix);
        if (length >= n && strcasecmp(info->path + length - n, suffix) == 0) {
            activity = true;
            break;
        }
    }
    if (!activity) return TV_REC_OK;
    if (std::fwrite(info->path, 1, length + 1, entries.names) != length + 1) return TV_REC_ERR_IO;
    if (size > entries.remaining) return TV_REC_ERR_CORRUPT_DATA;
    entries.remaining -= size;
    char name[48];
    std::snprintf(name, sizeof(name), "entry-%zu", entries.index++);
    const int fd = openat(entries.directory, name, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0600);
    if (fd < 0) return TV_REC_ERR_IO;
    size_t offset = 0;
    while (offset < size) {
        const auto written = write(fd, bytes + offset, size - offset);
        if (written < 0 && errno == EINTR) continue;
        if (written <= 0) break;
        offset += static_cast<size_t>(written);
    }
    const bool closed = close(fd) == 0;
    return closed && offset == size ? TV_REC_OK : TV_REC_ERR_IO;
}
}

extern "C" JNIEXPORT jint JNICALL
Java_com_traverse_app_ui_io_AndroidImportArchive_extractNative(JNIEnv* env, jobject, jint fd,
                                                               jstring directory, jlong limit) {
    if (!directory || limit < 0) return TV_REC_ERR_INVALID_ARG;
    const char* path = env->GetStringUTFChars(directory, nullptr);
    if (!path) return TV_REC_ERR_OUT_OF_MEMORY;
    const int dir_fd = open(path, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
    env->ReleaseStringUTFChars(directory, path);
    if (dir_fd < 0) return TV_REC_ERR_IO;
    const int names_fd = openat(dir_fd, "names", O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0600);
    FILE* names = names_fd < 0 ? nullptr : fdopen(names_fd, "wb");
    if (!names) {
        if (names_fd >= 0) close(names_fd);
        close(dir_fd);
        return TV_REC_ERR_IO;
    }
    Entries entries{dir_fd, names, 0, static_cast<uint64_t>(limit)};
    const auto status = tv_rec_stream_zip_fd(fd, stage_entry, &entries);
    const bool saved = std::fclose(names) == 0;
    close(dir_fd);
    return saved ? status : TV_REC_ERR_IO;
}
