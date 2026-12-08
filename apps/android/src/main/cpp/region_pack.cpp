#include "tv_route_core.h"
#include <jni.h>

namespace {
class UtfChars {
public:
    UtfChars(JNIEnv* env, jstring value) : env_(env), value_(value),
        chars_(env->GetStringUTFChars(value, nullptr)) {}
    ~UtfChars() { if (chars_) env_->ReleaseStringUTFChars(value_, chars_); }
    const char* get() const { return chars_; }
private:
    JNIEnv* env_;
    jstring value_;
    const char* chars_;
};
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_traverse_app_di_RegionPackRouting_assemble(JNIEnv* env, jobject, jstring path,
                                                    jstring epoch, jstring directory) {
    UtfChars source(env, path);
    if (!source.get()) return nullptr;
    UtfChars version(env, epoch);
    if (!version.get()) return nullptr;
    UtfChars output(env, directory);
    if (!output.get()) return nullptr;
    const tv_route_pack_input_t pack{source.get(), version.get()};
    tv_route_assembly_result_t result{};
    if (tv_route_assemble_packs(&pack, 1, output.get(), 0, 0, &result) != TV_ROUTE_OK) return nullptr;
    return env->NewStringUTF(result.combined_tar_path);
}
