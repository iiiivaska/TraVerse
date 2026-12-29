#include "tv_route_core.h"
#include <jni.h>
#include <string>
#include <vector>

namespace {
constexpr jsize kMaxAssembledPacks = 64;
constexpr size_t kMaxPathChars = 4096u;

class UtfChars {
public:
    UtfChars(JNIEnv* env, jstring value)
        : env_(env),
          value_(value),
          chars_(nullptr) {
        if (value) {
            chars_ = env->GetStringUTFChars(value, nullptr);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                chars_ = nullptr;
            }
        }
    }

    ~UtfChars() {
        if (chars_) {
            env_->ReleaseStringUTFChars(value_, chars_);
        }
    }

    const char* get() const { return chars_; }

private:
    JNIEnv* env_;
    jstring value_;
    const char* chars_;
};

bool is_safe_path_no_traversal(const std::string& path) {
    if (path.empty() || path.size() > kMaxPathChars) return false;
    size_t seg_start = 0u;
    for (size_t i = 0u; i <= path.size(); ++i) {
        const char ch = (i < path.size()) ? path[i] : '\0';
        if (ch == '/' || ch == '\\' || ch == '\0') {
            if ((i - seg_start) == 2u && path[seg_start] == '.' && path[seg_start + 1u] == '.') {
                return false;
            }
            seg_start = i + 1u;
        } else if (static_cast<unsigned char>(ch) < 0x20u) {
            return false;
        }
    }
    return true;
}
}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_traverse_app_di_RegionPackRouting_assemble(JNIEnv* env, jobject, jstring path,
                                                    jstring epoch, jstring directory) {
    if (!path || !epoch || !directory) return nullptr;
    try {
        UtfChars source(env, path);
        if (!source.get()) return nullptr;
        UtfChars version(env, epoch);
        if (!version.get()) return nullptr;
        UtfChars output(env, directory);
        if (!output.get()) return nullptr;
        const std::string source_str(source.get());
        const std::string version_str(version.get());
        const std::string output_str(output.get());
        if (!is_safe_path_no_traversal(source_str) || version_str.empty() || !is_safe_path_no_traversal(output_str)) {
            return nullptr;
        }
        const tv_route_pack_input_t pack{source_str.c_str(), version_str.c_str()};
        tv_route_assembly_result_t result{};
        if (tv_route_assemble_packs(&pack, 1u, output_str.c_str(), 0u, 0u, &result) != TV_ROUTE_OK) {
            return nullptr;
        }
        if (result.combined_tar_path[0] == '\0') return nullptr;
        jstring out = env->NewStringUTF(result.combined_tar_path);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            return nullptr;
        }
        return out;
    } catch (...) {
        return nullptr;
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_traverse_app_di_RegionPackRouting_assemblePacks(JNIEnv* env, jobject,
                                                         jobjectArray paths,
                                                         jobjectArray epochs,
                                                         jstring directory) {
    if (!paths || !epochs || !directory) return nullptr;
    try {
        const jsize count = env->GetArrayLength(paths);
        if (count < 1 || count > kMaxAssembledPacks || count != env->GetArrayLength(epochs)) {
            return nullptr;
        }
        UtfChars output(env, directory);
        if (!output.get()) return nullptr;
        const std::string output_str(output.get());
        if (!is_safe_path_no_traversal(output_str)) return nullptr;

        std::vector<std::string> path_storage;
        std::vector<std::string> epoch_storage;
        path_storage.reserve(static_cast<size_t>(count));
        epoch_storage.reserve(static_cast<size_t>(count));

        for (jsize i = 0; i < count; ++i) {
            auto path_obj = static_cast<jstring>(env->GetObjectArrayElement(paths, i));
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                if (path_obj) env->DeleteLocalRef(path_obj);
                return nullptr;
            }
            auto epoch_obj = static_cast<jstring>(env->GetObjectArrayElement(epochs, i));
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                if (path_obj) env->DeleteLocalRef(path_obj);
                if (epoch_obj) env->DeleteLocalRef(epoch_obj);
                return nullptr;
            }
            if (!path_obj || !epoch_obj) {
                if (path_obj) env->DeleteLocalRef(path_obj);
                if (epoch_obj) env->DeleteLocalRef(epoch_obj);
                return nullptr;
            }

            std::string p_str;
            std::string e_str;
            {
                UtfChars p_utf(env, path_obj);
                if (p_utf.get()) {
                    UtfChars e_utf(env, epoch_obj);
                    if (e_utf.get()) {
                        p_str.assign(p_utf.get());
                        e_str.assign(e_utf.get());
                    }
                }
            }
            env->DeleteLocalRef(path_obj);
            env->DeleteLocalRef(epoch_obj);

            if (!is_safe_path_no_traversal(p_str) || e_str.empty() || e_str.size() > 256u) {
                return nullptr;
            }
            path_storage.push_back(std::move(p_str));
            epoch_storage.push_back(std::move(e_str));
        }

        std::vector<tv_route_pack_input_t> inputs;
        inputs.reserve(static_cast<size_t>(count));
        for (size_t i = 0u; i < static_cast<size_t>(count); ++i) {
            inputs.push_back(tv_route_pack_input_t{path_storage[i].c_str(), epoch_storage[i].c_str()});
        }

        tv_route_assembly_result_t result{};
        if (tv_route_assemble_packs(inputs.data(), inputs.size(), output_str.c_str(), 0u, 0u, &result) != TV_ROUTE_OK) {
            return nullptr;
        }
        if (result.combined_tar_path[0] == '\0') return nullptr;
        jstring out = env->NewStringUTF(result.combined_tar_path);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            return nullptr;
        }
        return out;
    } catch (...) {
        return nullptr;
    }
}
