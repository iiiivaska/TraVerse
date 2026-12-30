#include <jni.h>

#include "tv_fog_core.h"
#include "tv_fog_volumetric_sdf.h"
#include "tv_gazetteer.h"
#include "tv_rec_core.h"
#include "../src/fog_h3_inputs.hpp"
#include "tv_route_core.h"
#include "tv_world_tile_router.h"

#include <atomic>
#include <bit>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <exception>
#include <fcntl.h>
#include <limits>
#include <string>
#include <thread>
#include <type_traits>
#include <unistd.h>
#include <unordered_set>
#include <vector>

extern "C" {
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetH3CellsNative(
    JNIEnv*, jclass, jlong, jlongArray);
JNIEXPORT jbyteArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfPairNative(
    JNIEnv*, jclass, jlong, jlong, jint, jlong, jdoubleArray, jdoubleArray, jintArray, jdoubleArray, jdoubleArray, jlongArray);
JNIEXPORT jlongArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_parseImportTrackFdNative(JNIEnv*, jclass, jint, jint);
JNIEXPORT jlongArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_streamImportArchiveFdNative(JNIEnv*, jclass, jint);
JNIEXPORT jlong JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_latLngToCellNative(JNIEnv*, jclass, jdouble, jdouble, jint);
JNIEXPORT jlongArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_gridDiskK1Native(JNIEnv*, jclass, jlong);
JNIEXPORT jbyteArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_zstdDecompressNative(JNIEnv*, jclass, jbyteArray, jint);
JNIEXPORT jlongArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_trackToCellsWithElevationNative(
    JNIEnv*, jclass, jlongArray, jint, jboolean, jdoubleArray);
JNIEXPORT jdoubleArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_classifySegmentsNative(
    JNIEnv*, jclass, jlongArray, jdoubleArray);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_recAbiVersionNative(JNIEnv*, jclass);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_recH3PinMajorNative(JNIEnv*, jclass);
JNIEXPORT jlong JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walOpenNative(JNIEnv*, jclass, jstring);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walAppendFixNative(
    JNIEnv*, jclass, jlong, jlong, jdouble, jdouble, jfloat, jfloat, jfloat, jint, jint);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walCloseNative(JNIEnv*, jclass, jlong);
JNIEXPORT jdoubleArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walRecoverNative(JNIEnv*, jclass, jstring, jlong);
JNIEXPORT jdoubleArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_clipCirclesNative(
    JNIEnv*, jclass, jlongArray, jdoubleArray, jfloatArray, jintArray, jdoubleArray, jdouble, jdouble, jlong);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_parseImportFdNative(JNIEnv*, jclass, jint, jint);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeAbiVersionNative(JNIEnv*, jclass);
JNIEXPORT jstring JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeComputeNative(
    JNIEnv*, jclass, jlong, jdoubleArray, jdouble, jdouble, jdoubleArray);
JNIEXPORT jstring JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeComputeWithCostingNative(
    JNIEnv*, jclass, jlong, jdoubleArray, jdouble, jdouble, jint, jdoubleArray);
JNIEXPORT jlong JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeOpenActorNative(
    JNIEnv*, jclass, jstring);
JNIEXPORT void JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeCloseActorNative(
    JNIEnv*, jclass, jlong);
JNIEXPORT jbyteArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeComputeWithOptionsV3Native(
    JNIEnv*, jclass, jlong, jdoubleArray, jdouble, jdouble, jint, jint, jint, jint, jdoubleArray);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_gazetteerBuildFromPmtilesNative(
    JNIEnv*, jclass, jstring, jstring, jintArray);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogAbiVersionNative(JNIEnv*, jclass);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogH3PinMajorNative(JNIEnv*, jclass);
JNIEXPORT jlong JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogCreateNative(JNIEnv*, jclass);
JNIEXPORT void JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogDestroyNative(JNIEnv*, jclass, jlong);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSetExploredCellsNative(
    JNIEnv*, jclass, jlong, jlongArray, jlongArray, jdoubleArray, jfloatArray);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSetCorridorsNative(
    JNIEnv*, jclass, jlong, jdoubleArray, jfloatArray, jintArray);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSubmitViewportNative(
    JNIEnv*, jclass, jlong, jdouble, jdouble, jdouble, jdouble, jdouble, jfloat, jfloat, jlong);
JNIEXPORT jfloatArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogAcquireLatestNative(
    JNIEnv*, jclass, jlong, jlong, jint, jlongArray, jdoubleArray);
JNIEXPORT jfloatArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogPrepareSyncNative(
    JNIEnv*, jclass, jlong, jdouble, jdouble, jdouble, jdouble, jdouble, jfloat, jfloat, jlong, jlongArray, jdoubleArray);
JNIEXPORT jbyteArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaNative(
    JNIEnv*, jclass, jint, jint, jint);
JNIEXPORT jbyteArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaV2Native(
    JNIEnv*, jclass, jint, jint, jint, jint, jfloatArray);
JNIEXPORT jbyteArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildStippleTileRgbaNative(
    JNIEnv*, jclass, jint, jint, jint);
JNIEXPORT jbyteArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildDemReliefV2Native(
    JNIEnv*, jclass, jdoubleArray, jshortArray, jdoubleArray, jintArray, jfloatArray, jintArray);
JNIEXPORT jdoubleArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_cellToLatLngNative(
    JNIEnv*, jclass, jlong);
JNIEXPORT jlong JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_cellToParentNative(
    JNIEnv*, jclass, jlong, jint);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_cellsToFogInputsBatchNative(
    JNIEnv*, jclass, jlongArray, jlongArray, jlongArray, jdoubleArray, jdoubleArray);
JNIEXPORT jlong JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionCreateNative(
    JNIEnv*, jclass, jint);
JNIEXPORT void JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionDestroyNative(
    JNIEnv*, jclass, jlong);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetStyleNative(
    JNIEnv*, jclass, jlong, jint);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetMaxFacetsNative(
    JNIEnv*, jclass, jlong, jint);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetCellsNative(
    JNIEnv*, jclass, jlong, jlongArray, jlongArray, jlongArray, jdoubleArray, jdoubleArray);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetPrivacyCirclesNative(
    JNIEnv*, jclass, jlong, jdoubleArray);
JNIEXPORT jbyteArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildNative(
    JNIEnv*, jclass, jlong, jdouble, jdouble, jdouble, jdouble, jdouble, jint, jboolean, jlongArray);
JNIEXPORT jbyteArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildExactPolygonsNative(
    JNIEnv*, jclass, jlong, jdoubleArray, jdoubleArray, jintArray, jint, jdoubleArray, jboolean, jlongArray);
JNIEXPORT jbyteArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildAmphitheaterNative(
    JNIEnv*, jclass, jlong, jdouble, jdouble, jdouble, jdouble, jdouble, jint, jdouble, jdouble, jlongArray);
JNIEXPORT jlong JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterCreate(
    JNIEnv*, jclass, jint);
JNIEXPORT void JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterDestroy(
    JNIEnv*, jclass, jlong);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterSetPacks(
    JNIEnv*, jclass, jlong, jobjectArray, jobjectArray, jdoubleArray, jintArray, jbyteArray, jlongArray);
JNIEXPORT jbyteArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterGetTile(
    JNIEnv*, jclass, jlong, jint, jint, jint, jlongArray);
JNIEXPORT jlong JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterGeneration(
    JNIEnv*, jclass, jlong);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterOpenFdCount(
    JNIEnv*, jclass, jlong);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogVolumetricSdfAbiVersionNative(
    JNIEnv*, jclass);
JNIEXPORT jdouble JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogVolumetricDissolveWidthMetersNative(
    JNIEnv*, jclass, jdouble);
JNIEXPORT jbyteArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildVolumetricNoise3dRgba8Native(
    JNIEnv*, jclass, jint, jint);
JNIEXPORT jlong JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfSessionCreateNative(
    JNIEnv*, jclass);
JNIEXPORT void JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfSessionDestroyNative(
    JNIEnv*, jclass, jlong);
JNIEXPORT jshortArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfBuildViewportR16fNative(
    JNIEnv*, jclass, jlong, jlong, jdoubleArray, jdoubleArray, jintArray, jdoubleArray, jdoubleArray, jlongArray);
JNIEXPORT jshortArray JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfPatchUnlockedHexR16fNative(
    JNIEnv*, jclass, jlong, jlong, jdouble, jdouble, jdoubleArray, jdoubleArray, jdoubleArray, jlongArray);
JNIEXPORT jint JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogComputeVolumetricFrameUniformsNative(
    JNIEnv*, jclass, jdoubleArray, jdoubleArray, jdoubleArray, jdoubleArray, jfloatArray, jintArray, jfloatArray);
JNIEXPORT void JNICALL Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogVolumetricThemeInitDefaultNative(
    JNIEnv*, jclass, jint, jfloatArray, jintArray);
}

namespace {

enum class MockObjKind { Class, String, ByteArray, LongArray, DoubleArray, FloatArray, IntArray, ShortArray, ObjectArray };

struct MockObj {
    MockObjKind kind;
    std::string str;
    std::vector<jbyte> bytes;
    std::vector<jlong> longs;
    std::vector<jdouble> doubles;
    std::vector<jfloat> floats;
    std::vector<jint> ints;
    std::vector<jshort> shorts;
    std::vector<std::string> str_elements;
};

struct MockJniState {
    using JniTableT = std::remove_const_t<std::remove_pointer_t<decltype(JNIEnv::functions)>>;
    JNIEnv env{};
    JniTableT table{};
    std::unordered_set<MockObj*> live_refs;
    int active_utf_pins = 0;
    bool exception_pending = false;
    bool inject_exception_on_set_region = false;
    bool fail_short_copy = false;
    std::string last_exception_class;
    std::string last_exception_msg;

    static MockJniState* from(JNIEnv* e) {
        return reinterpret_cast<MockJniState*>(e);
    }

    MockObj* alloc(MockObjKind kind) {
        auto* o = new MockObj();
        o->kind = kind;
        live_refs.insert(o);
        return o;
    }

    void release_ref(jobject ref) {
        auto* o = reinterpret_cast<MockObj*>(ref);
        if (o != nullptr && live_refs.erase(o) > 0) {
            delete o;
        }
    }

    void clear_exception() {
        exception_pending = false;
        last_exception_class.clear();
        last_exception_msg.clear();
    }

    ~MockJniState() {
        for (MockObj* o : live_refs) {
            delete o;
        }
        live_refs.clear();
    }
};

jclass mock_FindClass(JNIEnv* env, const char* name) {
    auto* s = MockJniState::from(env);
    MockObj* o = s->alloc(MockObjKind::Class);
    o->str = name ? name : "";
    return reinterpret_cast<jclass>(o);
}

jint mock_ThrowNew(JNIEnv* env, jclass clazz, const char* msg) {
    auto* s = MockJniState::from(env);
    auto* c = reinterpret_cast<MockObj*>(clazz);
    s->exception_pending = true;
    s->last_exception_class = c ? c->str : "";
    s->last_exception_msg = msg ? msg : "";
    return 0;
}

jboolean mock_ExceptionCheck(JNIEnv* env) {
    return MockJniState::from(env)->exception_pending ? JNI_TRUE : JNI_FALSE;
}

void mock_DeleteLocalRef(JNIEnv* env, jobject ref) {
    MockJniState::from(env)->release_ref(ref);
}

jstring mock_NewStringUTF(JNIEnv* env, const char* utf) {
    auto* s = MockJniState::from(env);
    MockObj* o = s->alloc(MockObjKind::String);
    o->str = utf ? utf : "";
    return reinterpret_cast<jstring>(o);
}

jsize mock_GetStringUTFLength(JNIEnv* /*env*/, jstring str) {
    auto* o = reinterpret_cast<MockObj*>(str);
    return o ? static_cast<jsize>(o->str.size()) : 0;
}

const char* mock_GetStringUTFChars(JNIEnv* env, jstring str, jboolean* is_copy) {
    auto* s = MockJniState::from(env);
    auto* o = reinterpret_cast<MockObj*>(str);
    if (is_copy != nullptr) *is_copy = JNI_FALSE;
    s->active_utf_pins += 1;
    return o ? o->str.c_str() : nullptr;
}

void mock_ReleaseStringUTFChars(JNIEnv* env, jstring /*str*/, const char* /*chars*/) {
    MockJniState::from(env)->active_utf_pins -= 1;
}

jsize mock_GetArrayLength(JNIEnv* /*env*/, jarray arr) {
    auto* o = reinterpret_cast<MockObj*>(arr);
    if (!o) return 0;
    switch (o->kind) {
        case MockObjKind::ByteArray: return static_cast<jsize>(o->bytes.size());
        case MockObjKind::LongArray: return static_cast<jsize>(o->longs.size());
        case MockObjKind::DoubleArray: return static_cast<jsize>(o->doubles.size());
        case MockObjKind::FloatArray: return static_cast<jsize>(o->floats.size());
        case MockObjKind::IntArray: return static_cast<jsize>(o->ints.size());
        case MockObjKind::ShortArray: return static_cast<jsize>(o->shorts.size());
        case MockObjKind::ObjectArray: return static_cast<jsize>(o->str_elements.size());
        default: return 0;
    }
}

jobject mock_GetObjectArrayElement(JNIEnv* env, jobjectArray arr, jsize index) {
    auto* s = MockJniState::from(env);
    auto* o = reinterpret_cast<MockObj*>(arr);
    if (!o || index < 0 || static_cast<size_t>(index) >= o->str_elements.size()) {
        s->exception_pending = true;
        s->last_exception_class = "java/lang/ArrayIndexOutOfBoundsException";
        return nullptr;
    }
    if (o->str_elements[static_cast<size_t>(index)] == "__NULL__") {
        return nullptr;
    }
    MockObj* elem = s->alloc(MockObjKind::String);
    elem->str = o->str_elements[static_cast<size_t>(index)];
    return reinterpret_cast<jobject>(elem);
}

jbyteArray mock_NewByteArray(JNIEnv* env, jsize len) {
    auto* s = MockJniState::from(env);
    MockObj* o = s->alloc(MockObjKind::ByteArray);
    o->bytes.assign(static_cast<size_t>(len), 0);
    return reinterpret_cast<jbyteArray>(o);
}

void mock_GetByteArrayRegion(JNIEnv* /*env*/, jbyteArray arr, jsize start, jsize len, jbyte* buf) {
    auto* o = reinterpret_cast<MockObj*>(arr);
    std::memcpy(buf, o->bytes.data() + start, static_cast<size_t>(len) * sizeof(jbyte));
}

void mock_SetByteArrayRegion(JNIEnv* env, jbyteArray arr, jsize start, jsize len, const jbyte* buf) {
    auto* s = MockJniState::from(env);
    if (s->inject_exception_on_set_region) {
        s->exception_pending = true;
        s->last_exception_class = "java/lang/ArrayIndexOutOfBoundsException";
        return;
    }
    auto* o = reinterpret_cast<MockObj*>(arr);
    std::memcpy(o->bytes.data() + start, buf, static_cast<size_t>(len) * sizeof(jbyte));
}

jdoubleArray mock_NewDoubleArray(JNIEnv* env, jsize len) {
    auto* s = MockJniState::from(env);
    MockObj* o = s->alloc(MockObjKind::DoubleArray);
    o->doubles.assign(static_cast<size_t>(len), 0.0);
    return reinterpret_cast<jdoubleArray>(o);
}

jfloatArray mock_NewFloatArray(JNIEnv* env, jsize len) {
    auto* s = MockJniState::from(env);
    MockObj* o = s->alloc(MockObjKind::FloatArray);
    o->floats.assign(static_cast<size_t>(len), 0.0f);
    return reinterpret_cast<jfloatArray>(o);
}

jshortArray mock_NewShortArray(JNIEnv* env, jsize len) {
    auto* s = MockJniState::from(env);
    MockObj* o = s->alloc(MockObjKind::ShortArray);
    o->shorts.assign(static_cast<size_t>(len), 0);
    return reinterpret_cast<jshortArray>(o);
}

void mock_GetLongArrayRegion(JNIEnv* /*env*/, jlongArray arr, jsize start, jsize len, jlong* buf) {
    auto* o = reinterpret_cast<MockObj*>(arr);
    std::memcpy(buf, o->longs.data() + start, static_cast<size_t>(len) * sizeof(jlong));
}

void mock_GetDoubleArrayRegion(JNIEnv* /*env*/, jdoubleArray arr, jsize start, jsize len, jdouble* buf) {
    auto* o = reinterpret_cast<MockObj*>(arr);
    std::memcpy(buf, o->doubles.data() + start, static_cast<size_t>(len) * sizeof(jdouble));
}

void mock_GetFloatArrayRegion(JNIEnv* /*env*/, jfloatArray arr, jsize start, jsize len, jfloat* buf) {
    auto* o = reinterpret_cast<MockObj*>(arr);
    std::memcpy(buf, o->floats.data() + start, static_cast<size_t>(len) * sizeof(jfloat));
}

void mock_GetIntArrayRegion(JNIEnv* /*env*/, jintArray arr, jsize start, jsize len, jint* buf) {
    auto* o = reinterpret_cast<MockObj*>(arr);
    std::memcpy(buf, o->ints.data() + start, static_cast<size_t>(len) * sizeof(jint));
}

void mock_GetShortArrayRegion(JNIEnv* /*env*/, jshortArray arr, jsize start, jsize len, jshort* buf) {
    auto* o = reinterpret_cast<MockObj*>(arr);
    std::memcpy(buf, o->shorts.data() + start, static_cast<size_t>(len) * sizeof(jshort));
}

void mock_SetDoubleArrayRegion(JNIEnv* env, jdoubleArray arr, jsize start, jsize len, const jdouble* buf) {
    auto* s = MockJniState::from(env);
    if (s->inject_exception_on_set_region) {
        s->exception_pending = true;
        s->last_exception_class = "java/lang/ArrayIndexOutOfBoundsException";
        return;
    }
    auto* o = reinterpret_cast<MockObj*>(arr);
    std::memcpy(o->doubles.data() + start, buf, static_cast<size_t>(len) * sizeof(jdouble));
}

void mock_SetFloatArrayRegion(JNIEnv* env, jfloatArray arr, jsize start, jsize len, const jfloat* buf) {
    auto* s = MockJniState::from(env);
    if (s->inject_exception_on_set_region) {
        s->exception_pending = true;
        s->last_exception_class = "java/lang/ArrayIndexOutOfBoundsException";
        return;
    }
    auto* o = reinterpret_cast<MockObj*>(arr);
    std::memcpy(o->floats.data() + start, buf, static_cast<size_t>(len) * sizeof(jfloat));
}

void mock_SetLongArrayRegion(JNIEnv* env, jlongArray arr, jsize start, jsize len, const jlong* buf) {
    auto* s = MockJniState::from(env);
    if (s->inject_exception_on_set_region) {
        s->exception_pending = true;
        s->last_exception_class = "java/lang/ArrayIndexOutOfBoundsException";
        return;
    }
    auto* o = reinterpret_cast<MockObj*>(arr);
    std::memcpy(o->longs.data() + start, buf, static_cast<size_t>(len) * sizeof(jlong));
}

void mock_SetIntArrayRegion(JNIEnv* env, jintArray arr, jsize start, jsize len, const jint* buf) {
    auto* s = MockJniState::from(env);
    if (s->inject_exception_on_set_region) {
        s->exception_pending = true;
        s->last_exception_class = "java/lang/ArrayIndexOutOfBoundsException";
        return;
    }
    auto* o = reinterpret_cast<MockObj*>(arr);
    std::memcpy(o->ints.data() + start, buf, static_cast<size_t>(len) * sizeof(jint));
}

void mock_SetShortArrayRegion(JNIEnv* env, jshortArray arr, jsize start, jsize len, const jshort* buf) {
    auto* s = MockJniState::from(env);
    if (s->inject_exception_on_set_region || s->fail_short_copy) {
        s->exception_pending = true;
        s->last_exception_class = "java/lang/ArrayIndexOutOfBoundsException";
        return;
    }
    auto* o = reinterpret_cast<MockObj*>(arr);
    std::memcpy(o->shorts.data() + start, buf, static_cast<size_t>(len) * sizeof(jshort));
}

void init_mock(MockJniState& state) {
    std::memset(&state.table, 0, sizeof(state.table));
    state.table.FindClass = mock_FindClass;
    state.table.ThrowNew = mock_ThrowNew;
    state.table.ExceptionCheck = mock_ExceptionCheck;
    state.table.DeleteLocalRef = mock_DeleteLocalRef;
    state.table.NewStringUTF = mock_NewStringUTF;
    state.table.GetStringUTFLength = mock_GetStringUTFLength;
    state.table.GetStringUTFChars = mock_GetStringUTFChars;
    state.table.ReleaseStringUTFChars = mock_ReleaseStringUTFChars;
    state.table.GetArrayLength = mock_GetArrayLength;
    state.table.NewByteArray = mock_NewByteArray;
    state.table.GetByteArrayRegion = mock_GetByteArrayRegion;
    state.table.SetByteArrayRegion = mock_SetByteArrayRegion;
    state.table.NewDoubleArray = mock_NewDoubleArray;
    state.table.NewLongArray = [](JNIEnv* env, jsize len) -> jlongArray {
        auto* obj = MockJniState::from(env)->alloc(MockObjKind::LongArray);
        obj->longs.resize(len);
        return reinterpret_cast<jlongArray>(obj);
    };
    state.table.NewFloatArray = mock_NewFloatArray;
    state.table.NewShortArray = mock_NewShortArray;
    state.table.GetLongArrayRegion = mock_GetLongArrayRegion;
    state.table.GetDoubleArrayRegion = mock_GetDoubleArrayRegion;
    state.table.GetFloatArrayRegion = mock_GetFloatArrayRegion;
    state.table.GetIntArrayRegion = mock_GetIntArrayRegion;
    state.table.GetShortArrayRegion = mock_GetShortArrayRegion;
    state.table.SetDoubleArrayRegion = mock_SetDoubleArrayRegion;
    state.table.SetFloatArrayRegion = mock_SetFloatArrayRegion;
    state.table.SetLongArrayRegion = mock_SetLongArrayRegion;
    state.table.SetIntArrayRegion = mock_SetIntArrayRegion;
    state.table.SetShortArrayRegion = mock_SetShortArrayRegion;
    state.table.GetObjectArrayElement = mock_GetObjectArrayElement;
    state.env.functions = &state.table;
}

uint16_t read_le_u16(const uint8_t* p) {
    return static_cast<uint16_t>(p[0]) | (static_cast<uint16_t>(p[1]) << 8u);
}

uint32_t read_le_u32(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) | (static_cast<uint32_t>(p[1]) << 8u) |
           (static_cast<uint32_t>(p[2]) << 16u) | (static_cast<uint32_t>(p[3]) << 24u);
}

void append_varint(std::vector<uint8_t>& dst, uint64_t v) {
    while (v >= 0x80u) {
        dst.push_back(static_cast<uint8_t>((v & 0x7fu) | 0x80u));
        v >>= 7u;
    }
    dst.push_back(static_cast<uint8_t>(v));
}

void append_le_u32(std::vector<uint8_t>& dst, uint32_t v) {
    dst.push_back(static_cast<uint8_t>(v & 0xffu));
    dst.push_back(static_cast<uint8_t>((v >> 8u) & 0xffu));
    dst.push_back(static_cast<uint8_t>((v >> 16u) & 0xffu));
    dst.push_back(static_cast<uint8_t>((v >> 24u) & 0xffu));
}

void append_le_u64(std::vector<uint8_t>& dst, uint64_t v) {
    append_le_u32(dst, static_cast<uint32_t>(v & 0xffffffffu));
    append_le_u32(dst, static_cast<uint32_t>(v >> 32u));
}

void append_pbf_str(std::vector<uint8_t>& dst, uint32_t field, const std::string& s) {
    append_varint(dst, (static_cast<uint64_t>(field) << 3u) | 2u);
    append_varint(dst, s.size());
    dst.insert(dst.end(), s.begin(), s.end());
}

void append_pbf_bytes(std::vector<uint8_t>& dst, uint32_t field, const std::vector<uint8_t>& b) {
    append_varint(dst, (static_cast<uint64_t>(field) << 3u) | 2u);
    append_varint(dst, b.size());
    dst.insert(dst.end(), b.begin(), b.end());
}

uint64_t zxy_to_tile_id(uint8_t z, uint32_t x, uint32_t y) {
    const uint64_t base = ((1ull << (2u * z)) - 1ull) / 3ull;
    const uint64_t n = 1ull << z;
    uint64_t d = 0u;
    uint64_t cx = x, cy = y;
    for (uint64_t s = n / 2u; s > 0u; s >>= 1u) {
        const uint64_t rx = (cx & s) > 0u ? 1u : 0u;
        const uint64_t ry = (cy & s) > 0u ? 1u : 0u;
        d += s * s * ((uint64_t{3} * rx) ^ ry);
        if (ry == 0u) {
            if (rx == 1u) {
                cx = n - 1u - cx;
                cy = n - 1u - cy;
            }
            std::swap(cx, cy);
        }
    }
    return base + d;
}

bool write_synthetic_active_tiles_tar(const std::string& path) {
    std::vector<uint8_t> tile_payload(4096u);
    for (size_t i = 0u; i < tile_payload.size(); ++i) {
        tile_payload[i] = static_cast<uint8_t>((i * 31u) & 0xFFu);
    }
    struct Spec {
        const char* name;
        uint32_t packed_id;
    };
    const Spec specs[] = {
        {"0/003/198.gph", (3198u << 3u) | 0u},
        {"1/051/313.gph", (51313u << 3u) | 1u},
        {"2/000/820/133.gph", (820133u << 3u) | 2u},
        {"2/000/821/573.gph", (821573u << 3u) | 2u},
    };
    const size_t index_size = size_t{4} * 16u;
    const size_t index_padded = ((index_size + 511u) / 512u) * 512u;
    std::vector<uint8_t> index_buf;
    index_buf.reserve(index_size);
    uint64_t cursor = 512u + index_padded;
    for (const auto& s : specs) {
        const uint64_t data_off = cursor + 512u;
        append_le_u64(index_buf, data_off);
        append_le_u32(index_buf, s.packed_id);
        append_le_u32(index_buf, static_cast<uint32_t>(tile_payload.size()));
        cursor = data_off + ((tile_payload.size() + 511u) / 512u) * 512u;
    }

    std::vector<uint8_t> tar;
    auto write_member = [&](const char* name, const std::vector<uint8_t>& data) {
        uint8_t hdr[512]{};
        std::strncpy(reinterpret_cast<char*>(hdr), name, 99u);
        std::snprintf(reinterpret_cast<char*>(hdr + 100), 8u, "%07o", 0644u);
        std::snprintf(reinterpret_cast<char*>(hdr + 108), 8u, "%07o", 0u);
        std::snprintf(reinterpret_cast<char*>(hdr + 116), 8u, "%07o", 0u);
        std::snprintf(reinterpret_cast<char*>(hdr + 124), 12u, "%011llo", static_cast<unsigned long long>(data.size()));
        std::snprintf(reinterpret_cast<char*>(hdr + 136), 12u, "%011llo", 0ull);
        std::memset(hdr + 148, ' ', 8u);
        hdr[156] = '0';
        std::memcpy(hdr + 257, "ustar\0", 6u);
        hdr[263] = '0';
        hdr[264] = '0';
        unsigned sum = 0u;
        for (size_t i = 0u; i < 512u; ++i) sum += hdr[i];
        std::snprintf(reinterpret_cast<char*>(hdr + 148), 7u, "%06o", sum);
        hdr[154] = '\0';
        hdr[155] = ' ';
        tar.insert(tar.end(), hdr, hdr + 512u);
        tar.insert(tar.end(), data.begin(), data.end());
        const size_t rem = data.size() % 512u;
        if (rem != 0u) tar.insert(tar.end(), 512u - rem, 0u);
    };
    write_member("index.bin", index_buf);
    for (const auto& s : specs) write_member(s.name, tile_payload);
    tar.insert(tar.end(), 1024u, 0u);

    FILE* f = std::fopen(path.c_str(), "wb");
    if (!f) return false;
    const bool ok = std::fwrite(tar.data(), 1u, tar.size(), f) == tar.size();
    return std::fclose(f) == 0 && ok;
}

bool write_synthetic_pmtiles_minsk(const std::string& path) {
    // Build minimal uncompressed MVT tile at z=12 containing a Russian street & park
    auto build_mvt = []() {
        std::vector<uint8_t> tile;
        auto add_layer = [&](const std::string& layer_name, const std::string& k1, const std::string& v1, const std::string& k2, const std::string& v2) {
            std::vector<uint8_t> lbuf;
            append_pbf_str(lbuf, 1u, layer_name);
            std::vector<uint8_t> fbuf;
            std::vector<uint8_t> tags;
            append_varint(tags, 0u);
            append_varint(tags, 0u);
            append_varint(tags, 1u);
            append_varint(tags, 1u);
            append_pbf_bytes(fbuf, 2u, tags);
            append_varint(fbuf, (3u << 3u) | 0u);
            append_varint(fbuf, 1u);
            std::vector<uint8_t> geom;
            append_varint(geom, (1u << 3u) | 1u);
            append_varint(geom, static_cast<uint32_t>(2048 << 1));
            append_varint(geom, static_cast<uint32_t>(2048 << 1));
            append_pbf_bytes(fbuf, 4u, geom);
            append_pbf_bytes(lbuf, 2u, fbuf);
            append_pbf_str(lbuf, 3u, k1);
            append_pbf_str(lbuf, 3u, k2);
            std::vector<uint8_t> vm1;
            append_pbf_str(vm1, 1u, v1);
            append_pbf_bytes(lbuf, 4u, vm1);
            std::vector<uint8_t> vm2;
            append_pbf_str(vm2, 1u, v2);
            append_pbf_bytes(lbuf, 4u, vm2);
            append_varint(lbuf, (5u << 3u) | 0u);
            append_varint(lbuf, 4096u);
            append_varint(lbuf, (15u << 3u) | 0u);
            append_varint(lbuf, 2u);
            append_pbf_bytes(tile, 3u, lbuf);
        };
        add_layer("transportation_name", "name:ru", "Проспект Независимости", "name:en", "Independence Avenue");
        add_layer("park", "name:ru", "Парк Горького", "class", "park");
        return tile;
    };

    const std::vector<uint8_t> mvt = build_mvt();
    // z=12 tile roughly covering Minsk (53.90, 27.56): x=2361, y=1322
    const uint64_t tid = zxy_to_tile_id(12u, 2361u, 1322u);
    std::vector<uint8_t> root_dir;
    append_varint(root_dir, 1u);
    append_varint(root_dir, tid);
    append_varint(root_dir, 1u);
    append_varint(root_dir, mvt.size());
    append_varint(root_dir, 1u); // offset 0 + 1

    const uint64_t root_off = 127u;
    const uint64_t leaf_off = root_off + root_dir.size();
    const uint64_t data_off = leaf_off;

    std::vector<uint8_t> file;
    file.insert(file.end(), {'P', 'M', 'T', 'i', 'l', 'e', 's', 3u});
    append_le_u64(file, root_off);
    append_le_u64(file, root_dir.size());
    append_le_u64(file, 0u);
    append_le_u64(file, 0u);
    append_le_u64(file, leaf_off);
    append_le_u64(file, 0u);
    append_le_u64(file, data_off);
    append_le_u64(file, mvt.size());
    append_le_u64(file, 1u);
    append_le_u64(file, 1u);
    append_le_u64(file, 1u);
    file.push_back(1u); // clustered
    file.push_back(1u); // internal compression: none
    file.push_back(1u); // tile compression: none
    file.push_back(1u); // MVT
    file.push_back(12u);
    file.push_back(12u);
    while (file.size() < 127u) file.push_back(0u);
    file.insert(file.end(), root_dir.begin(), root_dir.end());
    file.insert(file.end(), mvt.begin(), mvt.end());

    FILE* f = std::fopen(path.c_str(), "wb");
    if (!f) return false;
    const bool ok = std::fwrite(file.data(), 1u, file.size(), f) == file.size();
    return std::fclose(f) == 0 && ok;
}

#define CHECK(cond, msg)                                                                           \
    do {                                                                                           \
        if (!(cond)) {                                                                             \
            std::fprintf(stderr, "FAIL [%s:%d]: %s\n", __FILE__, __LINE__, (msg));                 \
            return EXIT_FAILURE;                                                                   \
        }                                                                                          \
    } while (0)

}  // namespace

int run_jni_tests() {
    MockJniState jni;
    init_mock(jni);
    JNIEnv* env = &jni.env;

    // 1. ABI & H3 pin parity
    CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_recAbiVersionNative(env, nullptr) == 1, "rec abi");
    CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_recH3PinMajorNative(env, nullptr) == 4, "rec h3");
    CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeAbiVersionNative(env, nullptr) == 1, "route abi");
    CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogAbiVersionNative(env, nullptr) == 1, "fog abi");
    CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogH3PinMajorNative(env, nullptr) == 4, "fog h3");

    // 2. WAL lifecycle + double-close safety + NaN rejection + local-ref/UTF-pin hygiene
    std::string wal_path = "/tmp/tv_jni_test_wal_" + std::to_string(::getpid()) + ".wal";
    ::unlink(wal_path.c_str());
    jstring jpath = mock_NewStringUTF(env, wal_path.c_str());
    const jlong wal_handle = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walOpenNative(env, nullptr, jpath);
    CHECK(wal_handle > 0, "walOpenNative must return positive handle");
    CHECK(jni.active_utf_pins == 0, "UTF chars must be released after walOpenNative");

    const jint nan_status = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walAppendFixNative(
        env, nullptr, wal_handle, 1000, std::numeric_limits<double>::quiet_NaN(), 13.3501, 35.0f, 5.0f, 6.0f, 0, 0);
    CHECK(nan_status == TV_REC_ERR_INVALID_ARG, "NaN coordinate must fail");
    CHECK(jni.exception_pending && jni.last_exception_class == "java/lang/IllegalArgumentException", "NaN must throw IAE");
    jni.clear_exception();

    for (int i = 0; i < 5; ++i) {
        const jint st = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walAppendFixNative(
            env, nullptr, wal_handle, 1000 + i * 1000, 52.5145 + i * 0.0002, 13.3501, 35.0f, 4.0f, 6.5f, 0, 0);
        CHECK(st == TV_REC_OK, "valid fix append must succeed");
    }

    CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walCloseNative(env, nullptr, wal_handle) == TV_REC_OK,
          "first close must succeed");
    CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walCloseNative(env, nullptr, wal_handle) == TV_REC_ERR_INVALID_ARG,
          "second close must not double-free");

    jdoubleArray rec_arr = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walRecoverNative(env, nullptr, jpath, 30000);
    CHECK(rec_arr != nullptr && !jni.exception_pending, "walRecoverNative must succeed");
    auto* rec_obj = reinterpret_cast<MockObj*>(rec_arr);
    CHECK(rec_obj->doubles.size() == 5u + 5u * 7u, "expected 5 recovered fixes");
    CHECK(static_cast<int>(rec_obj->doubles[0]) == TV_REC_OK, "recovery status OK");
    CHECK(static_cast<int>(rec_obj->doubles[4]) == 5, "fix count == 5");
    jni.release_ref(rec_arr);

    // 3. Pending JVM exception during SetDoubleArrayRegion must free C11 struct and release local ref
    jni.inject_exception_on_set_region = true;
    jdoubleArray failed_rec = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walRecoverNative(env, nullptr, jpath, 30000);
    CHECK(failed_rec == nullptr && jni.exception_pending, "injected exception must abort cleanly");
    jni.inject_exception_on_set_region = false;
    jni.clear_exception();
    jni.release_ref(jpath);
    ::unlink(wal_path.c_str());

    // 4. Circle clipper bounds check (negative radius rejected) + valid midpoint clip
    MockObj* ts_arr = jni.alloc(MockObjKind::LongArray);
    ts_arr->longs = {1000, 2000, 3000};
    MockObj* coord_arr = jni.alloc(MockObjKind::DoubleArray);
    coord_arr->doubles = {52.5000, 13.3501, 52.5145, 13.3501, 52.5300, 13.3501};
    MockObj* meta_arr = jni.alloc(MockObjKind::FloatArray);
    meta_arr->floats = {35.0f, 5.0f, 6.0f, 35.0f, 5.0f, 6.0f, 35.0f, 5.0f, 6.0f};
    MockObj* seg_arr = jni.alloc(MockObjKind::IntArray);
    seg_arr->ints = {0, 0, 0};
    MockObj* bad_circle = jni.alloc(MockObjKind::DoubleArray);
    bad_circle->doubles = {52.5145, 13.3501, -50.0};

    jdoubleArray bad_clip = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_clipCirclesNative(
        env, nullptr,
        reinterpret_cast<jlongArray>(ts_arr),
        reinterpret_cast<jdoubleArray>(coord_arr),
        reinterpret_cast<jfloatArray>(meta_arr),
        reinterpret_cast<jintArray>(seg_arr),
        reinterpret_cast<jdoubleArray>(bad_circle),
        50.0, 150.0, 42);
    CHECK(bad_clip == nullptr && jni.exception_pending, "negative circle radius must throw IAE");
    jni.clear_exception();

    bad_circle->doubles = {52.5145, 13.3501, 500.0};
    jdoubleArray ok_clip = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_clipCirclesNative(
        env, nullptr,
        reinterpret_cast<jlongArray>(ts_arr),
        reinterpret_cast<jdoubleArray>(coord_arr),
        reinterpret_cast<jfloatArray>(meta_arr),
        reinterpret_cast<jintArray>(seg_arr),
        reinterpret_cast<jdoubleArray>(bad_circle),
        50.0, 150.0, 42);
    CHECK(ok_clip != nullptr && !jni.exception_pending, "valid circle clip must succeed");
    auto* clip_obj = reinterpret_cast<MockObj*>(ok_clip);
    CHECK(static_cast<int>(clip_obj->doubles[0]) == TV_REC_OK, "clip status OK");
    CHECK(clip_obj->doubles[1] >= 50.0 && clip_obj->doubles[1] <= 150.0, "applied trim in [50, 150]");
    CHECK(static_cast<int>(clip_obj->doubles[2]) >= 2, "midpoint pass must split into >= 2 segments");
    jni.release_ref(ok_clip);
    jni.release_ref(reinterpret_cast<jobject>(ts_arr));
    jni.release_ref(reinterpret_cast<jobject>(coord_arr));
    jni.release_ref(reinterpret_cast<jobject>(meta_arr));
    jni.release_ref(reinterpret_cast<jobject>(seg_arr));
    jni.release_ref(reinterpret_cast<jobject>(bad_circle));

    // 5. TOCTOU-safe FD parsing (must borrow fd and NOT close it)
    std::string gpx_path = "/tmp/tv_jni_test_" + std::to_string(::getpid()) + ".gpx";
    {
        FILE* f = std::fopen(gpx_path.c_str(), "wb");
        CHECK(f != nullptr, "create temp gpx");
        const char* gpx = "<gpx><trk><trkseg>"
                          "<trkpt lat=\"52.5145\" lon=\"13.3501\"><time>2026-01-01T10:00:00Z</time></trkpt>"
                          "<trkpt lat=\"52.5150\" lon=\"13.3510\"><time>2026-01-01T10:00:05Z</time></trkpt>"
                          "</trkseg></trk></gpx>";
        std::fwrite(gpx, 1, std::strlen(gpx), f);
        std::fclose(f);
    }
    int fd = ::open(gpx_path.c_str(), O_RDONLY);
    CHECK(fd >= 0, "open temp gpx fd");
    const jint parsed_pts = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_parseImportFdNative(
        env, nullptr, fd, TV_REC_FMT_GPX);
    auto packed = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_parseImportTrackFdNative(
        env, nullptr, fd, TV_REC_FMT_GPX);
    CHECK(packed != nullptr && !jni.exception_pending, "full GPX import");
    const auto& words = reinterpret_cast<MockObj*>(packed)->longs;
    CHECK(words.size() == 19 && words[0] == TV_REC_OK && words[1] == TV_REC_FMT_GPX && words[2] == 2, "GPX track header");
    CHECK(std::bit_cast<double>(words[4]) == 52.5145, "GPX latitude preserved");
    jni.release_ref(packed);
    auto rejected = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_streamImportArchiveFdNative(env, nullptr, fd);
    CHECK(rejected && reinterpret_cast<MockObj*>(rejected)->longs[0] != TV_REC_OK, "non-archive rejected");
    jni.release_ref(rejected);
    CHECK(parsed_pts == 2, "parseImportFdNative must parse 2 GPX points");
    CHECK(::fcntl(fd, F_GETFD) != -1, "parseImportFdNative MUST NOT close borrowed fd");
    ::close(fd);
    ::unlink(gpx_path.c_str());

    CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_parseImportFdNative(env, nullptr, -1, TV_REC_FMT_GPX) < 0,
          "negative fd must fail");
    CHECK(jni.exception_pending, "negative fd must throw IAE");
    jni.clear_exception();

    // 6. Fog-prep create -> set cells -> prepareSync -> destroy (double-destroy safe)
    const jlong fog_h = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogCreateNative(env, nullptr);
    CHECK(fog_h > 0, "fogCreateNative must succeed");
    MockObj* cell_ids = jni.alloc(MockObjKind::LongArray);
    cell_ids->longs = {0x8a1f1d48a25ffffLL};
    MockObj* parent_ids = jni.alloc(MockObjKind::LongArray);
    parent_ids->longs = {0x871f1d48affffffLL};
    MockObj* cell_coords = jni.alloc(MockObjKind::DoubleArray);
    cell_coords->doubles = {52.5145, 13.3501};
    MockObj* cell_radii = jni.alloc(MockObjKind::FloatArray);
    cell_radii->floats = {65.0f};
    CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSetExploredCellsNative(
              env, nullptr, fog_h,
              reinterpret_cast<jlongArray>(cell_ids),
              reinterpret_cast<jlongArray>(parent_ids),
              reinterpret_cast<jdoubleArray>(cell_coords),
              reinterpret_cast<jfloatArray>(cell_radii)) == TV_FOG_OK,
          "fogSetExploredCellsNative must succeed");

    MockObj* fog_meta = jni.alloc(MockObjKind::LongArray);
    fog_meta->longs.assign(9, 0);
    MockObj* fog_anchors = jni.alloc(MockObjKind::DoubleArray);
    fog_anchors->doubles.assign(3, 0.0);
    jfloatArray fog_verts = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogPrepareSyncNative(
        env, nullptr, fog_h, 52.50, 52.53, 13.33, 13.38, 12.0, 45.0f, 0.15f, 1,
        reinterpret_cast<jlongArray>(fog_meta),
        reinterpret_cast<jdoubleArray>(fog_anchors));
    CHECK(fog_verts != nullptr && !jni.exception_pending, "fogPrepareSyncNative must succeed");
    CHECK(fog_meta->longs[0] == TV_FOG_OK && fog_meta->longs[1] == 1 && fog_meta->longs[2] == 1,
          "fog meta must report 1 culled cell at generation 1");
    CHECK(fog_anchors->doubles[0] > 0.5 && fog_anchors->doubles[0] < 0.6, "fog sync anchor_mercator_x");
    CHECK(fog_anchors->doubles[1] > 0.3 && fog_anchors->doubles[1] < 0.4, "fog sync anchor_mercator_y");
    CHECK(std::abs(fog_anchors->doubles[2] - 12.0) < 1e-6, "fog sync zoom == 12.0");
    jni.release_ref(fog_verts);
    jni.release_ref(reinterpret_cast<jobject>(fog_anchors));
    jni.release_ref(reinterpret_cast<jobject>(fog_meta));
    jni.release_ref(reinterpret_cast<jobject>(cell_ids));
    jni.release_ref(reinterpret_cast<jobject>(parent_ids));
    jni.release_ref(reinterpret_cast<jobject>(cell_coords));
    jni.release_ref(reinterpret_cast<jobject>(cell_radii));

    Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogDestroyNative(env, nullptr, fog_h);
    Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogDestroyNative(env, nullptr, fog_h);

    // 7. Route JNI boundary validation: NaN waypoints, oversized/odd arrays, stale handle
    MockObj* bad_wps = jni.alloc(MockObjKind::DoubleArray);
    bad_wps->doubles = {52.5145, std::numeric_limits<double>::quiet_NaN(), 52.5200, 13.3700};
    MockObj* route_metrics = jni.alloc(MockObjKind::DoubleArray);
    route_metrics->doubles.assign(5, 0.0);
    jstring bad_route = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeComputeNative(
        env, nullptr, 999999,
        reinterpret_cast<jdoubleArray>(bad_wps),
        500.0, 50.0,
        reinterpret_cast<jdoubleArray>(route_metrics));
    CHECK(bad_route == nullptr && jni.exception_pending, "NaN route waypoint must throw IAE");
    jni.clear_exception();

    bad_wps->doubles = {52.5145, 13.3501, 52.5200, 13.3700};
    jstring stale_route = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeComputeNative(
        env, nullptr, 999999,
        reinterpret_cast<jdoubleArray>(bad_wps),
        500.0, 50.0,
        reinterpret_cast<jdoubleArray>(route_metrics));
    CHECK(stale_route == nullptr && !jni.exception_pending, "stale actor handle must return null cleanly");
    CHECK(static_cast<int>(route_metrics->doubles[0]) == TV_ROUTE_ERR_INVALID_ARG, "stale actor status");

    jstring valid_costing_stale = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeComputeWithCostingNative(
        env, nullptr, 999999,
        reinterpret_cast<jdoubleArray>(bad_wps),
        500.0, 50.0, static_cast<jint>(TV_ROUTE_COSTING_BICYCLE_GRAVEL),
        reinterpret_cast<jdoubleArray>(route_metrics));
    CHECK(valid_costing_stale == nullptr && !jni.exception_pending, "valid costing with stale actor must return null cleanly");
    CHECK(static_cast<int>(route_metrics->doubles[0]) == TV_ROUTE_ERR_INVALID_ARG, "valid costing stale actor status");

    jstring invalid_costing = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeComputeWithCostingNative(
        env, nullptr, 999999,
        reinterpret_cast<jdoubleArray>(bad_wps),
        500.0, 50.0, 99,
        reinterpret_cast<jdoubleArray>(route_metrics));
    CHECK(invalid_costing == nullptr && jni.exception_pending, "invalid costing code must throw IAE");
    CHECK(jni.last_exception_class == "java/lang/IllegalArgumentException", "invalid costing exception class");
    jni.clear_exception();

    jni.release_ref(reinterpret_cast<jobject>(bad_wps));
    jni.release_ref(reinterpret_cast<jobject>(route_metrics));

    // 8. Oversized path rejected cleanly without leaking UTF chars
    std::string huge_path(5000, 'a');
    jstring jhuge = mock_NewStringUTF(env, huge_path.c_str());
    CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walOpenNative(env, nullptr, jhuge) == 0,
          "oversized WAL path must be rejected");
    CHECK(jni.exception_pending, "oversized WAL path must throw IAE");
    jni.clear_exception();
    jni.release_ref(jhuge);

    // 9. Async fog corridor + submitViewport + waitLatest slot release check
    const jlong fog_async = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogCreateNative(env, nullptr);
    CHECK(fog_async > 0, "fogCreateNative async");
    MockObj* corr_coords = jni.alloc(MockObjKind::DoubleArray);
    corr_coords->doubles = {52.5145, 13.3501, 52.5160, 13.3520};
    MockObj* corr_radii = jni.alloc(MockObjKind::FloatArray);
    corr_radii->floats = {50.0f, 50.0f};
    MockObj* corr_breaks = jni.alloc(MockObjKind::IntArray);
    corr_breaks->ints = {0, 0};
    CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSetCorridorsNative(
              env, nullptr, fog_async,
              reinterpret_cast<jdoubleArray>(corr_coords),
              reinterpret_cast<jfloatArray>(corr_radii),
              reinterpret_cast<jintArray>(corr_breaks)) == TV_FOG_OK,
          "fogSetCorridorsNative");
    CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSubmitViewportNative(
              env, nullptr, fog_async, 52.50, 52.53, 13.33, 13.38, 13.0, 30.0f, 0.15f, 1) == TV_FOG_OK,
          "fogSubmitViewportNative");
    MockObj* async_meta = jni.alloc(MockObjKind::LongArray);
    async_meta->longs.assign(9, 0);
    MockObj* async_anchors = jni.alloc(MockObjKind::DoubleArray);
    async_anchors->doubles.assign(3, 0.0);
    jfloatArray async_verts = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogAcquireLatestNative(
        env, nullptr, fog_async, 1, 2000,
        reinterpret_cast<jlongArray>(async_meta),
        reinterpret_cast<jdoubleArray>(async_anchors));
    CHECK(async_verts != nullptr && async_meta->longs[0] == TV_FOG_OK && async_meta->longs[1] == 1,
          "fogAcquireLatestNative waitLatest");
    CHECK(async_anchors->doubles[0] > 0.5 && async_anchors->doubles[0] < 0.6, "fog async anchor_mercator_x");
    CHECK(async_anchors->doubles[1] > 0.3 && async_anchors->doubles[1] < 0.4, "fog async anchor_mercator_y");
    CHECK(std::abs(async_anchors->doubles[2] - 13.0) < 1e-6, "fog async zoom == 13.0");
    jni.release_ref(async_verts);
    jni.release_ref(reinterpret_cast<jobject>(async_anchors));
    jni.release_ref(reinterpret_cast<jobject>(async_meta));
    jni.release_ref(reinterpret_cast<jobject>(corr_coords));
    jni.release_ref(reinterpret_cast<jobject>(corr_radii));
    jni.release_ref(reinterpret_cast<jobject>(corr_breaks));
    Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogDestroyNative(env, nullptr, fog_async);

    // 10. Concurrent HandleRegistry stress (WAL + Fog open/use/close races under TSan)
    {
        std::atomic<bool> race_failed{false};
        const jlong shared_fog =
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogCreateNative(env, nullptr);
        CHECK(shared_fog > 0, "shared fog handle create");

        std::vector<std::thread> workers;
        workers.reserve(4u);
        for (int t = 0; t < 4; ++t) {
            workers.emplace_back([&, t]() {
                MockJniState local_jni;
                init_mock(local_jni);
                JNIEnv* lenv = &local_jni.env;
                const std::string p = "/tmp/tv_jni_race_" + std::to_string(::getpid()) + "_" +
                                      std::to_string(t) + ".wal";
                for (int iter = 0; iter < 15; ++iter) {
                    ::unlink(p.c_str());
                    jstring jp = mock_NewStringUTF(lenv, p.c_str());
                    const jlong h = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walOpenNative(
                        lenv, nullptr, jp);
                    if (h <= 0) {
                        race_failed.store(true);
                    } else {
                        if (Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walAppendFixNative(
                                lenv, nullptr, h, 1000 + iter * 1000, 52.5145, 13.3501,
                                35.0f, 4.0f, 6.0f, 0, 0) != TV_REC_OK) {
                            race_failed.store(true);
                        }
                        if (Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_walCloseNative(
                                lenv, nullptr, h) != TV_REC_OK) {
                            race_failed.store(true);
                        }
                    }
                    local_jni.release_ref(jp);

                    const jlong fh =
                        Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogCreateNative(lenv, nullptr);
                    if (fh <= 0) {
                        race_failed.store(true);
                    } else {
                        (void)Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSubmitViewportNative(
                            lenv, nullptr, fh, 52.50, 52.53, 13.33, 13.38, 13.0, 30.0f, 0.15f, iter + 1);
                        Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogDestroyNative(
                            lenv, nullptr, fh);
                    }

                    // Concurrent submit + destroy race on the same HandleRegistry entry
                    (void)Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSubmitViewportNative(
                        lenv, nullptr, shared_fog, 52.50, 52.53, 13.33, 13.38, 13.0, 30.0f, 0.15f, iter + 1);
                    if (iter == 7) {
                        Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogDestroyNative(
                            lenv, nullptr, shared_fog);
                    }
                }
                ::unlink(p.c_str());
                if (local_jni.active_utf_pins != 0 || !local_jni.live_refs.empty()) {
                    race_failed.store(true);
                }
            });
        }
        for (auto& w : workers) {
            w.join();
        }
        Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogDestroyNative(env, nullptr, shared_fog);
        CHECK(!race_failed.load(), "concurrent HandleRegistry stress failed");
    }

    // 11. DEM anti-cheat, gridDiskK1, Zstd decompression & trackToCellsWithElevation JNI paths
    const jlong moscow_cell = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_latLngToCellNative(
        env, nullptr, 55.7539, 37.6208, 10);
    CHECK(moscow_cell != 0 && !jni.exception_pending, "latLngToCellNative Moscow");
    jlongArray disk_arr = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_gridDiskK1Native(
        env, nullptr, moscow_cell);
    CHECK(disk_arr != nullptr && !jni.exception_pending, "gridDiskK1Native succeeds");
    CHECK(reinterpret_cast<MockObj*>(disk_arr)->longs.size() == 7u, "gridDiskK1Native returns 7 hexes");
    jni.release_ref(disk_arr);

    // Zstd decompression JNI path + corrupt rejection
    const uint8_t raw_zstd[] = {0x28, 0xB5, 0x2F, 0xFD, 0x20, 0x05, 0x29, 0x00, 0x00, 'h', 'e', 'l', 'l', 'o'};
    MockObj* zstd_in = jni.alloc(MockObjKind::ByteArray);
    zstd_in->bytes.assign(reinterpret_cast<const jbyte*>(raw_zstd), reinterpret_cast<const jbyte*>(raw_zstd) + sizeof(raw_zstd));
    jbyteArray zstd_out = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_zstdDecompressNative(
        env, nullptr, reinterpret_cast<jbyteArray>(zstd_in), 1024);
    CHECK(zstd_out != nullptr && !jni.exception_pending, "zstdDecompressNative valid frame");
    CHECK(reinterpret_cast<MockObj*>(zstd_out)->bytes.size() == 5u &&
          std::memcmp(reinterpret_cast<MockObj*>(zstd_out)->bytes.data(), "hello", 5u) == 0,
          "zstdDecompressNative payload");
    jni.release_ref(zstd_out);
    CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_zstdDecompressNative(
              env, nullptr, reinterpret_cast<jbyteArray>(zstd_in), 2) == nullptr &&
          jni.exception_pending,
          "zstdDecompressNative rejects exceeding maxOutputBytes");
    jni.clear_exception();
    jni.release_ref(reinterpret_cast<jobject>(zstd_in));

    // classifySegmentsNative + trackToCellsWithElevationNative (55 km/h steep descent vs flat)
    MockObj* fast_words = jni.alloc(MockObjKind::LongArray);
    MockObj* steep_elevs = jni.alloc(MockObjKind::DoubleArray);
    MockObj* flat_elevs = jni.alloc(MockObjKind::DoubleArray);
    const double cos_lat = std::cos(55.75 * 3.14159265358979323846 / 180.0);
    const double dlon = 15.3 / (111320.0 * cos_lat);
    for (int s = 0; s <= 32; ++s) {
        const int64_t ts = 1760000000000LL + static_cast<int64_t>(s) * 1000LL;
        const double lat = 55.75;
        const double lon = 37.60 + static_cast<double>(s) * dlon;
        const float nanf_v = std::numeric_limits<float>::quiet_NaN();
        fast_words->longs.insert(fast_words->longs.end(), {
            ts,
            std::bit_cast<jlong>(lat),
            std::bit_cast<jlong>(lon),
            static_cast<jlong>(std::bit_cast<uint32_t>(nanf_v)),
            static_cast<jlong>(std::bit_cast<uint32_t>(0.0f)),
            static_cast<jlong>(std::bit_cast<uint32_t>(nanf_v)),
            0,
            0,
        });
        steep_elevs->doubles.push_back(300.0 - 0.05 * (static_cast<double>(s) * 15.3));
        flat_elevs->doubles.push_back(150.0);
    }
    jdoubleArray ac_steep = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_classifySegmentsNative(
        env, nullptr, reinterpret_cast<jlongArray>(fast_words), reinterpret_cast<jdoubleArray>(steep_elevs));
    CHECK(ac_steep != nullptr && !jni.exception_pending, "classifySegmentsNative steep");
    CHECK(static_cast<int>(reinterpret_cast<MockObj*>(ac_steep)->doubles[0]) == TV_REC_OK &&
          static_cast<int>(reinterpret_cast<MockObj*>(ac_steep)->doubles[4]) == 0,
          "steep descent has 0 motorized segments");
    jni.release_ref(ac_steep);

    jdoubleArray ac_flat = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_classifySegmentsNative(
        env, nullptr, reinterpret_cast<jlongArray>(fast_words), reinterpret_cast<jdoubleArray>(flat_elevs));
    CHECK(ac_flat != nullptr && !jni.exception_pending, "classifySegmentsNative flat");
    CHECK(static_cast<int>(reinterpret_cast<MockObj*>(ac_flat)->doubles[4]) >= 1,
          "flat fast run flagged as motorized");
    jni.release_ref(ac_flat);

    jlongArray cells_steep = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_trackToCellsWithElevationNative(
        env, nullptr, reinterpret_cast<jlongArray>(fast_words), 10, JNI_FALSE, reinterpret_cast<jdoubleArray>(steep_elevs));
    CHECK(cells_steep != nullptr && reinterpret_cast<MockObj*>(cells_steep)->longs.size() >= 4u,
          "steep descent unlocks hexes via DEM");
    jni.release_ref(cells_steep);

    jlongArray cells_flat = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_trackToCellsWithElevationNative(
        env, nullptr, reinterpret_cast<jlongArray>(fast_words), 10, JNI_FALSE, reinterpret_cast<jdoubleArray>(flat_elevs));
    CHECK(cells_flat != nullptr && reinterpret_cast<MockObj*>(cells_flat)->longs.empty(),
          "flat car unlocks 0 hexes");
    jni.release_ref(cells_flat);

    jlongArray cells_override = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_trackToCellsWithElevationNative(
        env, nullptr, reinterpret_cast<jlongArray>(fast_words), 10, JNI_TRUE, reinterpret_cast<jdoubleArray>(flat_elevs));
    CHECK(cells_override != nullptr && reinterpret_cast<MockObj*>(cells_override)->longs.size() >= 4u,
          "confirmed_descent restores hexes");
    jni.release_ref(cells_override);

    jni.release_ref(reinterpret_cast<jobject>(fast_words));
    jni.release_ref(reinterpret_cast<jobject>(steep_elevs));
    jni.release_ref(reinterpret_cast<jobject>(flat_elevs));

    // 12. Odin C11 ABI v3 routing JNI round-trip (maneuvers + invalid language + exception cleanup)
    {
        const std::string tar_path = "/tmp/tv_jni_route_v3_" + std::to_string(::getpid()) + ".tar";
        ::unlink(tar_path.c_str());
        CHECK(write_synthetic_active_tiles_tar(tar_path), "write synthetic active_tiles tar");
        jstring jtar = mock_NewStringUTF(env, tar_path.c_str());
        const jlong actor = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeOpenActorNative(
            env, nullptr, jtar);
        CHECK(actor > 0 && !jni.exception_pending, "routeOpenActorNative for v3");

        MockObj* wps_v3 = jni.alloc(MockObjKind::DoubleArray);
        wps_v3->doubles = {52.49000, 13.35010, 52.50200, 13.36000, 52.51450, 13.35010};
        MockObj* metrics_v3 = jni.alloc(MockObjKind::DoubleArray);
        metrics_v3->doubles.assign(6, 0.0);

        // Invalid language code must throw IAE
        jbyteArray bad_lang = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeComputeWithOptionsV3Native(
            env, nullptr, actor,
            reinterpret_cast<jdoubleArray>(wps_v3),
            500.0, 50.0,
            static_cast<jint>(TV_ROUTE_COSTING_BICYCLE_CITY),
            static_cast<jint>(TV_ROUTE_ROAD_BIKE_PATHS_QUIET),
            static_cast<jint>(TV_ROUTE_OPT_FASTEST),
            99,
            reinterpret_cast<jdoubleArray>(metrics_v3));
        CHECK(bad_lang == nullptr && jni.exception_pending, "invalid v3 language must throw IAE");
        jni.clear_exception();

        // Valid v3 RU route returns polyline6 + >= 2 Odin maneuvers (start + turn/destination)
        jbyteArray ok_v3 = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeComputeWithOptionsV3Native(
            env, nullptr, actor,
            reinterpret_cast<jdoubleArray>(wps_v3),
            500.0, 50.0,
            static_cast<jint>(TV_ROUTE_COSTING_BICYCLE_CITY),
            static_cast<jint>(TV_ROUTE_ROAD_BIKE_PATHS_QUIET),
            static_cast<jint>(TV_ROUTE_OPT_FASTEST),
            static_cast<jint>(TV_ROUTE_LANG_RU),
            reinterpret_cast<jdoubleArray>(metrics_v3));
        CHECK(ok_v3 != nullptr && !jni.exception_pending, "routeComputeWithOptionsV3Native must succeed");
        CHECK(static_cast<int>(metrics_v3->doubles[0]) == TV_ROUTE_OK, "v3 status OK");
        CHECK(metrics_v3->doubles[1] > 1000.0, "v3 distance > 1km");
        CHECK(static_cast<int>(metrics_v3->doubles[5]) >= 2, "v3 returns >= 2 Odin maneuvers");

        const auto& raw_bytes = reinterpret_cast<MockObj*>(ok_v3)->bytes;
        const auto* u8 = reinterpret_cast<const uint8_t*>(raw_bytes.data());
        CHECK(raw_bytes.size() >= 8u, "v3 payload header");
        const uint32_t poly_len = read_le_u32(u8);
        CHECK(poly_len > 0u && 8u + poly_len <= raw_bytes.size(), "v3 polyline6 non-empty");
        const uint32_t man_count = read_le_u32(u8 + 4u + poly_len);
        CHECK(man_count == static_cast<uint32_t>(metrics_v3->doubles[5]), "v3 maneuver count matches metric");
        // Walk all packed maneuvers and verify UTF-8 instruction non-empty on first maneuver
        size_t off = 8u + poly_len;
        bool saw_instruction = false;
        for (uint32_t mi = 0u; mi < man_count; ++mi) {
            CHECK(off + 36u <= raw_bytes.size(), "v3 maneuver fixed header bounds");
            off += 32u; // type, begin, end, roundabout, len, time
            const uint16_t s_len = read_le_u16(u8 + off);
            off += 2u;
            CHECK(off + s_len + 2u <= raw_bytes.size(), "v3 street bounds");
            off += s_len;
            const uint16_t i_len = read_le_u16(u8 + off);
            off += 2u;
            CHECK(off + i_len <= raw_bytes.size(), "v3 instruction bounds");
            if (i_len > 0u) saw_instruction = true;
            off += i_len;
        }
        CHECK(off == raw_bytes.size(), "v3 payload exact byte consumption");
        CHECK(saw_instruction, "v3 maneuver includes Odin verbal instruction");
        jni.release_ref(ok_v3);

        // Injected exception during SetByteArrayRegion must release local ref & free C11 tv_route_response_v3_t cleanly
        jni.inject_exception_on_set_region = true;
        jbyteArray exc_v3 = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeComputeWithOptionsV3Native(
            env, nullptr, actor,
            reinterpret_cast<jdoubleArray>(wps_v3),
            500.0, 50.0,
            static_cast<jint>(TV_ROUTE_COSTING_BICYCLE_CITY),
            static_cast<jint>(TV_ROUTE_ROAD_BIKE_PATHS_QUIET),
            static_cast<jint>(TV_ROUTE_OPT_FASTEST),
            static_cast<jint>(TV_ROUTE_LANG_EN),
            reinterpret_cast<jdoubleArray>(metrics_v3));
        CHECK(exc_v3 == nullptr && jni.exception_pending, "v3 pending exception aborts cleanly");
        jni.inject_exception_on_set_region = false;
        jni.clear_exception();

        Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_routeCloseActorNative(env, nullptr, actor);
        jni.release_ref(reinterpret_cast<jobject>(wps_v3));
        jni.release_ref(reinterpret_cast<jobject>(metrics_v3));
        jni.release_ref(jtar);
        ::unlink(tar_path.c_str());
    }

    // 13. PMTiles v3 -> TVGZ v1 Gazetteer JNI round-trip (Russian UTF-8 + bounds checks)
    {
        const std::string pm_path = "/tmp/tv_jni_gaz_" + std::to_string(::getpid()) + ".pmtiles";
        const std::string bin_path = "/tmp/tv_jni_gaz_" + std::to_string(::getpid()) + ".bin";
        ::unlink(pm_path.c_str());
        ::unlink(bin_path.c_str());
        CHECK(write_synthetic_pmtiles_minsk(pm_path), "write synthetic minsk pmtiles");

        jstring jpm = mock_NewStringUTF(env, pm_path.c_str());
        jstring jout = mock_NewStringUTF(env, bin_path.c_str());
        MockObj* short_stats = jni.alloc(MockObjKind::IntArray);
        short_stats->ints.assign(2, 0);
        CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_gazetteerBuildFromPmtilesNative(
                  env, nullptr, jpm, jout, reinterpret_cast<jintArray>(short_stats)) == TV_GAZETTEER_ERR_INVALID_ARG,
              "short stats array rejected");
        CHECK(jni.exception_pending, "short stats array throws IAE");
        jni.clear_exception();
        jni.release_ref(reinterpret_cast<jobject>(short_stats));

        MockObj* gaz_stats = jni.alloc(MockObjKind::IntArray);
        gaz_stats->ints.assign(3, 0);
        const jint gaz_rc = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_gazetteerBuildFromPmtilesNative(
            env, nullptr, jpm, jout, reinterpret_cast<jintArray>(gaz_stats));
        CHECK(gaz_rc == TV_GAZETTEER_OK && !jni.exception_pending, "gazetteerBuildFromPmtilesNative succeeds");
        CHECK(gaz_stats->ints[0] >= 1 && gaz_stats->ints[1] >= 2, "gazetteer scanned >=1 tile and wrote >=2 entries");

        // Verify TVGZ v1 magic & version on output file
        FILE* bf = std::fopen(bin_path.c_str(), "rb");
        CHECK(bf != nullptr, "open gazetteer_v1.bin");
        uint8_t hdr[12]{};
        CHECK(std::fread(hdr, 1u, sizeof(hdr), bf) == sizeof(hdr), "read TVGZ header");
        std::fclose(bf);
        CHECK(std::memcmp(hdr, "TVGZ", 4u) == 0, "TVGZ magic");
        CHECK(read_le_u16(hdr + 4u) == 1u, "TVGZ version 1");
        CHECK(read_le_u32(hdr + 8u) == static_cast<uint32_t>(gaz_stats->ints[1]), "TVGZ entry count matches stats");

        jni.release_ref(reinterpret_cast<jobject>(gaz_stats));
        jni.release_ref(jpm);
        jni.release_ref(jout);
        ::unlink(pm_path.c_str());
        ::unlink(bin_path.c_str());
    }

    // 14. Cartography 3.5 JNI round-trip: cloud/stipple periodic tiles + DEM v2 relief/terraces/contours
    {
        // Invalid cloud tile sizes must throw IAE
        for (const jint bad_sz : {100, 300, 513, 1088}) {
            jbyteArray bad_cloud = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaNative(
                env, nullptr, bad_sz, 42, static_cast<jint>(TV_FOG_CLOUD_PRESET_MACRO_ALABASTER));
            CHECK(bad_cloud == nullptr && jni.exception_pending, "invalid cloud tile size throws IAE");
            jni.clear_exception();
        }

        // Valid 64x64 and coprime 704x704 / 448x448 / 1024x1024 cloud tiles
        jbyteArray cloud = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaNative(
            env, nullptr, 64, 1337, static_cast<jint>(TV_FOG_CLOUD_PRESET_MACRO_ALABASTER));
        CHECK(cloud != nullptr && !jni.exception_pending, "valid cloud tile succeeds");
        const auto& cloud_bytes = reinterpret_cast<MockObj*>(cloud)->bytes;
        CHECK(cloud_bytes.size() == static_cast<size_t>(64u) * static_cast<size_t>(64u) * 4u,
              "cloud tile byte length == 64*64*4");
        bool any_alpha = false;
        for (size_t i = 3u; i < cloud_bytes.size(); i += 4u) {
            if (static_cast<uint8_t>(cloud_bytes[i]) > 0u) {
                any_alpha = true;
                break;
            }
        }
        CHECK(any_alpha, "Alabaster cloud tile has non-zero alpha");
        jni.release_ref(cloud);

        jbyteArray cloud_704 = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaNative(
            env, nullptr, 704, 2026, static_cast<jint>(TV_FOG_CLOUD_PRESET_MACRO_ALABASTER));
        CHECK(cloud_704 != nullptr && !jni.exception_pending, "704x704 macro cloud tile succeeds");
        CHECK(
            reinterpret_cast<MockObj*>(cloud_704)->bytes.size() ==
                static_cast<size_t>(704u) * static_cast<size_t>(704u) * 4u,
            "704x704 cloud tile byte length == 704*704*4"
        );
        jni.release_ref(cloud_704);

        jbyteArray cloud_448 = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaNative(
            env, nullptr, 448, 2026, static_cast<jint>(TV_FOG_CLOUD_PRESET_MICRO_OBSIDIAN));
        CHECK(cloud_448 != nullptr && !jni.exception_pending, "448x448 micro cloud tile succeeds");
        CHECK(
            reinterpret_cast<MockObj*>(cloud_448)->bytes.size() ==
                static_cast<size_t>(448u) * static_cast<size_t>(448u) * 4u,
            "448x448 cloud tile byte length == 448*448*4"
        );
        jni.release_ref(cloud_448);

        // Stipple remains strictly POT in [16..512] (704 and 1024 rejected)
        for (const jint bad_stipple_sz : {704, 1024}) {
            jbyteArray bad_stipple =
                Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildStippleTileRgbaNative(
                    env, nullptr, bad_stipple_sz, 77, static_cast<jint>(TV_FOG_THEME_ALPINE));
            CHECK(bad_stipple == nullptr && jni.exception_pending, "non-POT/oversized stipple tile throws IAE");
            jni.clear_exception();
        }

        // Sunlight HUD cloud tile must be all-zero transparent
        jbyteArray sun_cloud = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaNative(
            env, nullptr, 32, 1337, static_cast<jint>(TV_FOG_CLOUD_PRESET_MACRO_SUNLIGHT));
        CHECK(sun_cloud != nullptr && !jni.exception_pending, "sunlight cloud tile succeeds");
        const auto& sun_bytes = reinterpret_cast<MockObj*>(sun_cloud)->bytes;
        bool sun_all_zero = true;
        for (jbyte b : sun_bytes) {
            if (b != 0) {
                sun_all_zero = false;
                break;
            }
        }
        CHECK(sun_all_zero, "Sunlight cloud tile must be strictly zero");
        jni.release_ref(sun_cloud);

        // Valid 64x64 botanical stipple tile
        jbyteArray stipple = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildStippleTileRgbaNative(
            env, nullptr, 64, 77, static_cast<jint>(TV_FOG_THEME_ALPINE));
        CHECK(stipple != nullptr && !jni.exception_pending, "valid stipple tile succeeds");
        CHECK(
            reinterpret_cast<MockObj*>(stipple)->bytes.size() == static_cast<size_t>(64u) * 64u * 4u,
            "stipple size == 64*64*4"
        );
        jni.release_ref(stipple);

        // Injected exception during SetByteArrayRegion must clean up local ref cleanly
        jni.inject_exception_on_set_region = true;
        jbyteArray exc_cloud = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaNative(
            env, nullptr, 32, 7, static_cast<jint>(TV_FOG_CLOUD_PRESET_MICRO_OBSIDIAN));
        CHECK(exc_cloud == nullptr && jni.exception_pending, "cloud tile SetByteArrayRegion exception handled");
        jni.inject_exception_on_set_region = false;
        jni.clear_exception();

        // DEM relief v2 round-trip on synthetic hill
        MockObj* dem_coords = jni.alloc(MockObjKind::DoubleArray);
        MockObj* dem_elevs = jni.alloc(MockObjKind::ShortArray);
        for (int iy = 0; iy < 16; ++iy) {
            for (int ix = 0; ix < 16; ++ix) {
                const double lat = 55.70 + (static_cast<double>(iy) / 15.0) * 0.04;
                const double lon = 37.55 + (static_cast<double>(ix) / 15.0) * 0.06;
                const double dx = (static_cast<double>(ix) - 7.5) / 7.5;
                const double dy = (static_cast<double>(iy) - 7.5) / 7.5;
                const double elev = 120.0 + 110.0 * std::exp(-(dx * dx + dy * dy) * 2.2);
                dem_coords->doubles.push_back(lat);
                dem_coords->doubles.push_back(lon);
                dem_elevs->shorts.push_back(static_cast<jshort>(std::lround(elev)));
            }
        }
        MockObj* dem_bbox = jni.alloc(MockObjKind::DoubleArray);
        dem_bbox->doubles = {55.70, 55.74, 37.55, 37.61};
        MockObj* dem_iopts = jni.alloc(MockObjKind::IntArray);
        dem_iopts->ints = {128, 10, 20, static_cast<jint>(TV_FOG_DEM_PALETTE_ALPINE), 6, 128};
        MockObj* dem_fopts = jni.alloc(MockObjKind::FloatArray);
        dem_fopts->floats = {1.6f, 8.0f};
        MockObj* dem_meta = jni.alloc(MockObjKind::IntArray);
        dem_meta->ints.assign(4, 0);

        jbyteArray dem_out = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildDemReliefV2Native(
            env, nullptr,
            reinterpret_cast<jdoubleArray>(dem_coords),
            reinterpret_cast<jshortArray>(dem_elevs),
            reinterpret_cast<jdoubleArray>(dem_bbox),
            reinterpret_cast<jintArray>(dem_iopts),
            reinterpret_cast<jfloatArray>(dem_fopts),
            reinterpret_cast<jintArray>(dem_meta));
        CHECK(dem_out != nullptr && !jni.exception_pending, "fogBuildDemReliefV2Native succeeds on hill");
        CHECK(dem_meta->ints[0] == TV_FOG_OK, "DEM v2 status OK");
        CHECK(dem_meta->ints[1] > 0 && dem_meta->ints[2] > 0, "DEM v2 dimensions positive");
        CHECK(dem_meta->ints[3] >= 3, "DEM v2 emits >= 3 terrace bands");

        const auto& payload = reinterpret_cast<MockObj*>(dem_out)->bytes;
        const auto* u8 = reinterpret_cast<const uint8_t*>(payload.data());
        CHECK(payload.size() >= 12u, "DEM v2 packed header");
        const uint32_t rgba_len = read_le_u32(u8);
        CHECK(rgba_len == static_cast<uint32_t>(dem_meta->ints[1]) * static_cast<uint32_t>(dem_meta->ints[2]) * 4u,
              "DEM v2 rgba length matches w*h*4");
        const uint32_t contours_len = read_le_u32(u8 + static_cast<size_t>(4u) + static_cast<size_t>(rgba_len));
        const uint32_t terraces_len =
            read_le_u32(u8 + static_cast<size_t>(8u) + static_cast<size_t>(rgba_len) + static_cast<size_t>(contours_len));
        CHECK(
            static_cast<size_t>(12u) + static_cast<size_t>(rgba_len) + static_cast<size_t>(contours_len) +
                    static_cast<size_t>(terraces_len) ==
                payload.size(),
            "DEM v2 exact byte length"
        );
        const std::string contours_str(
            reinterpret_cast<const char*>(u8 + static_cast<size_t>(8u) + static_cast<size_t>(rgba_len)),
            static_cast<size_t>(contours_len)
        );
        const std::string terraces_str(
            reinterpret_cast<const char*>(
                u8 + static_cast<size_t>(12u) + static_cast<size_t>(rgba_len) + static_cast<size_t>(contours_len)
            ),
            static_cast<size_t>(terraces_len)
        );
        CHECK(contours_str.find("\"LineString\"") != std::string::npos, "DEM v2 contours contain LineString");
        CHECK(terraces_str.find("\"MultiPolygon\"") != std::string::npos, "DEM v2 terraces contain MultiPolygon");
        jni.release_ref(dem_out);

        // Injected exception on DEM SetByteArrayRegion must free ScopedDemOutputV2 and local refs
        jni.inject_exception_on_set_region = true;
        jbyteArray dem_exc = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildDemReliefV2Native(
            env, nullptr,
            reinterpret_cast<jdoubleArray>(dem_coords),
            reinterpret_cast<jshortArray>(dem_elevs),
            reinterpret_cast<jdoubleArray>(dem_bbox),
            reinterpret_cast<jintArray>(dem_iopts),
            reinterpret_cast<jfloatArray>(dem_fopts),
            reinterpret_cast<jintArray>(dem_meta));
        CHECK(dem_exc == nullptr && jni.exception_pending, "DEM v2 exception handled cleanly");
        jni.inject_exception_on_set_region = false;
        jni.clear_exception();

        jni.release_ref(reinterpret_cast<jobject>(dem_coords));
        jni.release_ref(reinterpret_cast<jobject>(dem_elevs));
        jni.release_ref(reinterpret_cast<jobject>(dem_bbox));
        jni.release_ref(reinterpret_cast<jobject>(dem_iopts));
        jni.release_ref(reinterpret_cast<jobject>(dem_fopts));
        jni.release_ref(reinterpret_cast<jobject>(dem_meta));
    }

    // 15. v2.2.0 Batch H3 Resolver (12,000 cells parity + empty/invalid/short-array guards)
    {
        // Null & short output array guards must throw IAE
        MockObj* one_id = jni.alloc(MockObjKind::LongArray);
        one_id->longs = {moscow_cell};
        MockObj* empty_long = jni.alloc(MockObjKind::LongArray);
        MockObj* one_dbl = jni.alloc(MockObjKind::DoubleArray);
        one_dbl->doubles.assign(1u, 0.0);

        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_cellsToFogInputsBatchNative(
                env, nullptr, nullptr,
                reinterpret_cast<jlongArray>(one_id),
                reinterpret_cast<jlongArray>(one_id),
                reinterpret_cast<jdoubleArray>(one_dbl),
                reinterpret_cast<jdoubleArray>(one_dbl)) == TV_REC_ERR_INVALID_ARG &&
                jni.exception_pending,
            "null cellIds throws IAE"
        );
        jni.clear_exception();

        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_cellsToFogInputsBatchNative(
                env, nullptr,
                reinterpret_cast<jlongArray>(one_id),
                reinterpret_cast<jlongArray>(empty_long),
                reinterpret_cast<jlongArray>(one_id),
                reinterpret_cast<jdoubleArray>(one_dbl),
                reinterpret_cast<jdoubleArray>(one_dbl)) == TV_REC_ERR_INVALID_ARG &&
                jni.exception_pending,
            "undersized outRes7Parents throws IAE"
        );
        jni.clear_exception();

        // Empty batch succeeds cleanly with 0 work
        MockObj* empty_dbl = jni.alloc(MockObjKind::DoubleArray);
        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_cellsToFogInputsBatchNative(
                env, nullptr,
                reinterpret_cast<jlongArray>(empty_long),
                reinterpret_cast<jlongArray>(empty_long),
                reinterpret_cast<jlongArray>(empty_long),
                reinterpret_cast<jdoubleArray>(empty_dbl),
                reinterpret_cast<jdoubleArray>(empty_dbl)) == TV_REC_OK &&
                !jni.exception_pending,
            "empty batch H3 succeeds"
        );

        // Invalid H3 cell returns TV_REC_ERR_INVALID_ARG cleanly without aborting
        one_id->longs = {0LL};
        MockObj* out_r7_one = jni.alloc(MockObjKind::LongArray);
        out_r7_one->longs.assign(1u, 0);
        MockObj* out_r8_one = jni.alloc(MockObjKind::LongArray);
        out_r8_one->longs.assign(1u, 0);
        MockObj* out_lat_one = jni.alloc(MockObjKind::DoubleArray);
        out_lat_one->doubles.assign(1u, 0.0);
        MockObj* out_lon_one = jni.alloc(MockObjKind::DoubleArray);
        out_lon_one->doubles.assign(1u, 0.0);
        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_cellsToFogInputsBatchNative(
                env, nullptr,
                reinterpret_cast<jlongArray>(one_id),
                reinterpret_cast<jlongArray>(out_r7_one),
                reinterpret_cast<jlongArray>(out_r8_one),
                reinterpret_cast<jdoubleArray>(out_lat_one),
                reinterpret_cast<jdoubleArray>(out_lon_one)) == TV_REC_ERR_INVALID_ARG &&
                !jni.exception_pending,
            "invalid H3 cell returns TV_REC_ERR_INVALID_ARG"
        );

        // 12,000 H3 Res 10 cells batch resolution + 1:1 parity against single-cell H3 calls
        constexpr size_t kScaleCount = 12000u;
        MockObj* batch_ids = jni.alloc(MockObjKind::LongArray);
        batch_ids->longs.resize(kScaleCount);
        for (size_t i = 0u; i < kScaleCount; ++i) {
            const size_t row_idx = i / 120u;
            const size_t col_idx = i % 120u;
            const double lat = 55.60 + static_cast<double>(row_idx) * 0.0022;
            const double lon = 37.40 + static_cast<double>(col_idx) * 0.0035;
            uint64_t cid = 0u;
            CHECK(tv_rec_lat_lng_to_cell(lat, lon, 10, &cid) == TV_REC_OK, "seed 12k H3 cells");
            batch_ids->longs[i] = static_cast<jlong>(cid);
        }
        MockObj* batch_r7 = jni.alloc(MockObjKind::LongArray);
        batch_r7->longs.assign(kScaleCount, 0);
        MockObj* batch_r8 = jni.alloc(MockObjKind::LongArray);
        batch_r8->longs.assign(kScaleCount, 0);
        MockObj* batch_lat = jni.alloc(MockObjKind::DoubleArray);
        batch_lat->doubles.assign(kScaleCount, 0.0);
        MockObj* batch_lon = jni.alloc(MockObjKind::DoubleArray);
        batch_lon->doubles.assign(kScaleCount, 0.0);

        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_cellsToFogInputsBatchNative(
                env, nullptr,
                reinterpret_cast<jlongArray>(batch_ids),
                reinterpret_cast<jlongArray>(batch_r7),
                reinterpret_cast<jlongArray>(batch_r8),
                reinterpret_cast<jdoubleArray>(batch_lat),
                reinterpret_cast<jdoubleArray>(batch_lon)) == TV_REC_OK &&
                !jni.exception_pending,
            "12k batch H3 resolution succeeds"
        );

        for (size_t idx : {size_t{0}, size_t{17}, size_t{1024}, size_t{6789}, kScaleCount - 1u}) {
            const jlong cell = batch_ids->longs[idx];
            const jlong expected_r7 = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_cellToParentNative(
                env, nullptr, cell, 7);
            const jlong expected_r8 = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_cellToParentNative(
                env, nullptr, cell, 8);
            jdoubleArray expected_center = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_cellToLatLngNative(
                env, nullptr, cell);
            CHECK(expected_center != nullptr && !jni.exception_pending, "single cellToLatLng");
            const auto& c_pair = reinterpret_cast<MockObj*>(expected_center)->doubles;
            CHECK(batch_r7->longs[idx] == expected_r7, "batch res7 matches single cellToParent(7)");
            CHECK(batch_r8->longs[idx] == expected_r8, "batch res8 matches single cellToParent(8)");
            CHECK(std::abs(batch_lat->doubles[idx] - c_pair[0]) < 1e-12, "batch lat matches single cellToLatLng");
            CHECK(std::abs(batch_lon->doubles[idx] - c_pair[1]) < 1e-12, "batch lon matches single cellToLatLng");
            jni.release_ref(expected_center);
        }

        // 16. v2.2.0 Sharp-Hex Fog Union Engine (SHARP_HEX default, exact polygons, Zoom-LOD, privacy circles, double-close)
        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionCreateNative(env, nullptr, 99) == 0 &&
                jni.exception_pending,
            "invalid fogUnion style throws IAE"
        );
        jni.clear_exception();

        const jlong union_h = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionCreateNative(
            env, nullptr, static_cast<jint>(TV_FOG_UNION_STYLE_SHARP_HEX));
        CHECK(union_h > 0 && !jni.exception_pending, "fogUnionCreateNative SHARP_HEX");

        // Exact sharp-hex polygons: 2 adjacent hexagons sharing 1 interior edge -> 1 outer ring (10 vertices -> 11 closed pairs, 0 Chaikin!) + 1 interior facet
        MockObj* ex_lats = jni.alloc(MockObjKind::DoubleArray);
        MockObj* ex_lons = jni.alloc(MockObjKind::DoubleArray);
        // Hex A (CCW): (55.750, 37.600) -> 6 vertices; Hex B shares edge (55.751, 37.602) - (55.752, 37.601)
        ex_lats->doubles = {
            55.7500, 55.7500, 55.7510, 55.7520, 55.7520, 55.7510,
            55.7510, 55.7520, 55.7530, 55.7530, 55.7520, 55.7510,
        };
        ex_lons->doubles = {
            37.6000, 37.6010, 37.6020, 37.6010, 37.6000, 37.5990,
            37.6020, 37.6010, 37.6020, 37.6030, 37.6040, 37.6030,
        };
        MockObj* ex_offs = jni.alloc(MockObjKind::IntArray);
        ex_offs->ints = {0, 6, 12};
        MockObj* u_meta = jni.alloc(MockObjKind::LongArray);
        u_meta->longs.assign(6u, 0);

        // Forged out-of-bounds offset must throw IAE before reading past ex_lats
        MockObj* bad_offs = jni.alloc(MockObjKind::IntArray);
        bad_offs->ints = {0, 6, 999};
        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildExactPolygonsNative(
                env, nullptr, union_h,
                reinterpret_cast<jdoubleArray>(ex_lats),
                reinterpret_cast<jdoubleArray>(ex_lons),
                reinterpret_cast<jintArray>(bad_offs),
                2, nullptr, JNI_TRUE,
                reinterpret_cast<jlongArray>(u_meta)) == nullptr &&
                jni.exception_pending,
            "forged cell_vertex_offsets out-of-bounds throws IAE"
        );
        jni.clear_exception();
        jni.release_ref(reinterpret_cast<jobject>(bad_offs));

        MockObj* nonzero_start_offs = jni.alloc(MockObjKind::IntArray);
        nonzero_start_offs->ints = {2, 6, 12};
        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildExactPolygonsNative(
                env, nullptr, union_h,
                reinterpret_cast<jdoubleArray>(ex_lats),
                reinterpret_cast<jdoubleArray>(ex_lons),
                reinterpret_cast<jintArray>(nonzero_start_offs),
                2, nullptr, JNI_TRUE,
                reinterpret_cast<jlongArray>(u_meta)) == nullptr &&
                jni.exception_pending,
            "non-zero cell_vertex_offsets[0] throws IAE"
        );
        jni.clear_exception();
        jni.release_ref(reinterpret_cast<jobject>(nonzero_start_offs));

        jbyteArray exact_payload = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildExactPolygonsNative(
            env, nullptr, union_h,
            reinterpret_cast<jdoubleArray>(ex_lats),
            reinterpret_cast<jdoubleArray>(ex_lons),
            reinterpret_cast<jintArray>(ex_offs),
            2, nullptr, JNI_TRUE,
            reinterpret_cast<jlongArray>(u_meta));
        CHECK(exact_payload != nullptr && !jni.exception_pending, "fogUnionBuildExactPolygonsNative succeeds");
        CHECK(u_meta->longs[0] == TV_FOG_OK, "exact polygon status OK");
        CHECK(u_meta->longs[1] == 1, "2 adjacent sharp hexes merge into ring_count == 1");
        CHECK(u_meta->longs[2] == 11, "exact sharp hex union has 10 vertices (11 closed pairs, 0 Chaikin)");
        CHECK(u_meta->longs[3] == 1, "shared edge emitted as 1 interior facet");
        jni.release_ref(exact_payload);

        // Session-based setCells (using 7-cell k=1 adjacent cluster in SHARP_HEX default style) -> ring_count == 1, 0 Chaikin
        jlongArray k1_disk = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_gridDiskK1Native(
            env, nullptr, moscow_cell);
        CHECK(k1_disk != nullptr, "k1_disk for sharp hex cluster");
        const auto k1_len = static_cast<size_t>(reinterpret_cast<MockObj*>(k1_disk)->longs.size());
        CHECK(k1_len == 7u, "7 adjacent H3 cells");
        MockObj* k1_r7 = jni.alloc(MockObjKind::LongArray);
        k1_r7->longs.assign(k1_len, 0);
        MockObj* k1_r8 = jni.alloc(MockObjKind::LongArray);
        k1_r8->longs.assign(k1_len, 0);
        MockObj* k1_lat = jni.alloc(MockObjKind::DoubleArray);
        k1_lat->doubles.assign(k1_len, 0.0);
        MockObj* k1_lon = jni.alloc(MockObjKind::DoubleArray);
        k1_lon->doubles.assign(k1_len, 0.0);
        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_cellsToFogInputsBatchNative(
                env, nullptr, k1_disk,
                reinterpret_cast<jlongArray>(k1_r7),
                reinterpret_cast<jlongArray>(k1_r8),
                reinterpret_cast<jdoubleArray>(k1_lat),
                reinterpret_cast<jdoubleArray>(k1_lon)) == TV_REC_OK,
            "resolve k1_disk batch"
        );
        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetCellsNative(
                env, nullptr, union_h, k1_disk,
                reinterpret_cast<jlongArray>(k1_r7),
                reinterpret_cast<jlongArray>(k1_r8),
                reinterpret_cast<jdoubleArray>(k1_lat),
                reinterpret_cast<jdoubleArray>(k1_lon)) == TV_FOG_OK,
            "fogUnionSetCellsNative k1_disk"
        );

        // Zoom-LOD progression: z=7.0 -> RES7, z=9.5 -> RES8, z=14.0 -> RES10
        jbyteArray lod7_out = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildNative(
            env, nullptr, union_h, 55.70, 55.80, 37.55, 37.70, 7.0,
            static_cast<jint>(TV_FOG_UNION_LOD_AUTO), JNI_FALSE,
            reinterpret_cast<jlongArray>(u_meta));
        CHECK(lod7_out != nullptr && u_meta->longs[4] == TV_FOG_UNION_LOD_RES7, "z=7.0 resolves RES7");
        jni.release_ref(lod7_out);

        jbyteArray lod8_out = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildNative(
            env, nullptr, union_h, 55.70, 55.80, 37.55, 37.70, 9.5,
            static_cast<jint>(TV_FOG_UNION_LOD_AUTO), JNI_FALSE,
            reinterpret_cast<jlongArray>(u_meta));
        CHECK(lod8_out != nullptr && u_meta->longs[4] == TV_FOG_UNION_LOD_RES8, "z=9.5 resolves RES8");
        jni.release_ref(lod8_out);

        jbyteArray lod10_out = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildNative(
            env, nullptr, union_h, 55.70, 55.80, 37.55, 37.70, 14.0,
            static_cast<jint>(TV_FOG_UNION_LOD_AUTO), JNI_TRUE,
            reinterpret_cast<jlongArray>(u_meta));
        CHECK(lod10_out != nullptr && u_meta->longs[4] == TV_FOG_UNION_LOD_RES10, "z=14.0 resolves RES10");
        CHECK(u_meta->longs[1] == 1, "7-cell k1 cluster produces ring_count == 1 in SHARP_HEX");
        CHECK(u_meta->longs[3] >= 6, "SHARP_HEX emits interior shared hex facets (0 in Chaikin mode)");
        jni.release_ref(lod10_out);

        // 16b. Cartography 3.5++ Stepped Amphitheater JNI (bounds validation, 6 GeoJSON frames, RES7 empty collar, exception cleanup)
        {
            MockObj* amph_meta = jni.alloc(MockObjKind::LongArray);
            amph_meta->longs.assign(3u, 0);

            // Null outMeta, negative inset, upper < macro, NaN inset -> throw IAE
            CHECK(
                Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildAmphitheaterNative(
                    env, nullptr, union_h, 55.70, 55.80, 37.55, 37.70, 15.6,
                    static_cast<jint>(TV_FOG_UNION_LOD_RES10), 68.0, 96.0, nullptr) == nullptr &&
                    jni.exception_pending,
                "amphitheater null outMeta throws IAE"
            );
            jni.clear_exception();

            CHECK(
                Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildAmphitheaterNative(
                    env, nullptr, union_h, 55.70, 55.80, 37.55, 37.70, 15.6,
                    static_cast<jint>(TV_FOG_UNION_LOD_RES10), -1.0, 96.0,
                    reinterpret_cast<jlongArray>(amph_meta)) == nullptr &&
                    jni.exception_pending,
                "amphitheater negative insetMacro throws IAE"
            );
            jni.clear_exception();

            CHECK(
                Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildAmphitheaterNative(
                    env, nullptr, union_h, 55.70, 55.80, 37.55, 37.70, 15.6,
                    static_cast<jint>(TV_FOG_UNION_LOD_RES10), 96.0, 68.0,
                    reinterpret_cast<jlongArray>(amph_meta)) == nullptr &&
                    jni.exception_pending,
                "amphitheater insetUpper < insetMacro throws IAE"
            );
            jni.clear_exception();

            CHECK(
                Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildAmphitheaterNative(
                    env, nullptr, union_h, 55.70, 55.80, 37.55, 37.70, 15.6,
                    static_cast<jint>(TV_FOG_UNION_LOD_RES10), std::numeric_limits<double>::quiet_NaN(), 96.0,
                    reinterpret_cast<jlongArray>(amph_meta)) == nullptr &&
                    jni.exception_pending,
                "amphitheater NaN inset throws IAE"
            );
            jni.clear_exception();

            // Valid RES10 amphitheater on k1_disk cluster -> 6 length-prefixed UTF-8 GeoJSON payloads
            jbyteArray amph_out = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildAmphitheaterNative(
                env, nullptr, union_h, 55.70, 55.80, 37.55, 37.70, 15.6,
                static_cast<jint>(TV_FOG_UNION_LOD_RES10), 68.0, 96.0,
                reinterpret_cast<jlongArray>(amph_meta));
            CHECK(amph_out != nullptr && !jni.exception_pending, "amphitheater RES10 succeeds");
            CHECK(amph_meta->longs[0] == TV_FOG_OK, "amphitheater status OK");
            CHECK(amph_meta->longs[1] == TV_FOG_UNION_LOD_RES10, "amphitheater resolved LOD == RES10");

            const auto& amph_bytes = reinterpret_cast<MockObj*>(amph_out)->bytes;
            const auto* ab_u8 = reinterpret_cast<const uint8_t*>(amph_bytes.data());
            size_t ab_off = 0u;
            std::string amph_parts[6];
            for (size_t pi = 0u; pi < 6u; ++pi) {
                CHECK(ab_off + 4u <= amph_bytes.size(), "amphitheater header bounds");
                const uint32_t seg_len = read_le_u32(ab_u8 + ab_off);
                ab_off += 4u;
                CHECK(static_cast<size_t>(seg_len) <= amph_bytes.size() - ab_off, "amphitheater segment bounds");
                amph_parts[pi].assign(
                    reinterpret_cast<const char*>(ab_u8 + ab_off),
                    static_cast<size_t>(seg_len)
                );
                ab_off += static_cast<size_t>(seg_len);
            }
            CHECK(ab_off == amph_bytes.size(), "amphitheater exact packed byte length");
            CHECK(amph_parts[0].find("\"Polygon\"") != std::string::npos, "M0 mask GeoJSON Polygon");
            CHECK(amph_parts[1].find("\"LineString\"") != std::string::npos, "M0 frontier GeoJSON LineString");
            CHECK(amph_parts[2].find("\"Polygon\"") != std::string::npos, "M_collar GeoJSON Polygon");
            CHECK(amph_parts[3].find("\"Polygon\"") != std::string::npos, "M1 macro GeoJSON Polygon");
            CHECK(amph_parts[4].find("\"Polygon\"") != std::string::npos, "M2 upper GeoJSON Polygon");
            CHECK(amph_parts[5].find("\"LineString\"") != std::string::npos, "M0 facets GeoJSON LineString");
            jni.release_ref(amph_out);

            // RES7 produces empty collar FeatureCollection
            jbyteArray amph_r7 = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildAmphitheaterNative(
                env, nullptr, union_h, 55.0, 56.5, 36.5, 38.5, 7.0,
                static_cast<jint>(TV_FOG_UNION_LOD_RES7), 68.0, 96.0,
                reinterpret_cast<jlongArray>(amph_meta));
            CHECK(amph_r7 != nullptr && !jni.exception_pending, "amphitheater RES7 succeeds");
            CHECK(amph_meta->longs[1] == TV_FOG_UNION_LOD_RES7, "amphitheater RES7 LOD");
            jni.release_ref(amph_r7);

            // Injected SetByteArrayRegion exception frees local jbyteArray cleanly (0 leaks)
            jni.inject_exception_on_set_region = true;
            jbyteArray amph_exc = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildAmphitheaterNative(
                env, nullptr, union_h, 55.70, 55.80, 37.55, 37.70, 15.6,
                static_cast<jint>(TV_FOG_UNION_LOD_RES10), 68.0, 96.0,
                reinterpret_cast<jlongArray>(amph_meta));
            CHECK(amph_exc == nullptr && jni.exception_pending, "amphitheater SetByteArrayRegion exception handled");
            jni.inject_exception_on_set_region = false;
            jni.clear_exception();

            jni.release_ref(reinterpret_cast<jobject>(amph_meta));
        }

        // Privacy circle exclusion: 800m circle around Moscow cell masks the entire k=1 cluster -> ring_count == 0
        MockObj* priv_circles = jni.alloc(MockObjKind::DoubleArray);
        priv_circles->doubles = {55.7539, 37.6208, 800.0};
        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetPrivacyCirclesNative(
                env, nullptr, union_h, reinterpret_cast<jdoubleArray>(priv_circles)) == TV_FOG_OK,
            "fogUnionSetPrivacyCirclesNative succeeds"
        );
        jbyteArray masked_out = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildNative(
            env, nullptr, union_h, 55.70, 55.80, 37.55, 37.70, 14.0,
            static_cast<jint>(TV_FOG_UNION_LOD_AUTO), JNI_FALSE,
            reinterpret_cast<jlongArray>(u_meta));
        CHECK(masked_out != nullptr && u_meta->longs[1] == 0, "privacy circle masks cluster -> ring_count == 0");
        jni.release_ref(masked_out);

        // Double-destroy safety + stale handle returns ERR_INVALID_ARG cleanly
        Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionDestroyNative(env, nullptr, union_h);
        Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionDestroyNative(env, nullptr, union_h);
        jbyteArray after_close = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionBuildNative(
            env, nullptr, union_h, 55.70, 55.80, 37.55, 37.70, 14.0,
            static_cast<jint>(TV_FOG_UNION_LOD_AUTO), JNI_FALSE,
            reinterpret_cast<jlongArray>(u_meta));
        CHECK(after_close == nullptr && !jni.exception_pending && u_meta->longs[0] == TV_FOG_ERR_INVALID_ARG,
              "build after destroy returns ERR_INVALID_ARG cleanly");

        jni.release_ref(reinterpret_cast<jobject>(priv_circles));
        jni.release_ref(k1_disk);
        jni.release_ref(reinterpret_cast<jobject>(k1_r7));
        jni.release_ref(reinterpret_cast<jobject>(k1_r8));
        jni.release_ref(reinterpret_cast<jobject>(k1_lat));
        jni.release_ref(reinterpret_cast<jobject>(k1_lon));
        jni.release_ref(reinterpret_cast<jobject>(ex_lats));
        jni.release_ref(reinterpret_cast<jobject>(ex_lons));
        jni.release_ref(reinterpret_cast<jobject>(ex_offs));
        jni.release_ref(reinterpret_cast<jobject>(u_meta));
        jni.release_ref(reinterpret_cast<jobject>(batch_ids));
        jni.release_ref(reinterpret_cast<jobject>(batch_r7));
        jni.release_ref(reinterpret_cast<jobject>(batch_r8));
        jni.release_ref(reinterpret_cast<jobject>(batch_lat));
        jni.release_ref(reinterpret_cast<jobject>(batch_lon));
        jni.release_ref(reinterpret_cast<jobject>(out_r7_one));
        jni.release_ref(reinterpret_cast<jobject>(out_r8_one));
        jni.release_ref(reinterpret_cast<jobject>(out_lat_one));
        jni.release_ref(reinterpret_cast<jobject>(out_lon_one));
        jni.release_ref(reinterpret_cast<jobject>(empty_dbl));
        jni.release_ref(reinterpret_cast<jobject>(one_dbl));
        jni.release_ref(reinterpret_cast<jobject>(empty_long));
        jni.release_ref(reinterpret_cast<jobject>(one_id));
    }

    // 17. Cartography 3.5++ fogBuildCloudTileRgbaV2Native bounds, 20 presets (0..19), 704/448 & exception hygiene
    {
        MockObj* valid_tuning = jni.alloc(MockObjKind::FloatArray);
        valid_tuning->floats = {
            0.34f, 0.30f, 0.022f, 0.22f, 1.03f, 0.78f, 1.08f,
            1.12f, 1.12f, 1.35f, 3.5f, 0.74f, 30.0f, 34.0f,
        };
        MockObj* short_tuning = jni.alloc(MockObjKind::FloatArray);
        short_tuning->floats.assign(13u, 0.5f);
        MockObj* nan_tuning = jni.alloc(MockObjKind::FloatArray);
        nan_tuning->floats = valid_tuning->floats;
        nan_tuning->floats[4] = std::numeric_limits<float>::quiet_NaN();
        MockObj* inf_tuning = jni.alloc(MockObjKind::FloatArray);
        inf_tuning->floats = valid_tuning->floats;
        inf_tuning->floats[9] = std::numeric_limits<float>::infinity();

        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaV2Native(
                env, nullptr, 64, 0x54563335, -1, 3, reinterpret_cast<jfloatArray>(valid_tuning)) == nullptr &&
                jni.exception_pending,
            "preset -1 must throw IAE"
        );
        jni.clear_exception();

        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaV2Native(
                env, nullptr, 64, 0x54563335, 20, 3, reinterpret_cast<jfloatArray>(valid_tuning)) == nullptr &&
                jni.exception_pending,
            "preset 20 must throw IAE"
        );
        jni.clear_exception();

        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaV2Native(
                env, nullptr, 64, 0x54563335, 0, -1, reinterpret_cast<jfloatArray>(valid_tuning)) == nullptr &&
                jni.exception_pending,
            "parallax_layers -1 must throw IAE"
        );
        jni.clear_exception();

        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaV2Native(
                env, nullptr, 64, 0x54563335, 0, 4, reinterpret_cast<jfloatArray>(valid_tuning)) == nullptr &&
                jni.exception_pending,
            "parallax_layers 4 must throw IAE"
        );
        jni.clear_exception();

        for (jint bad_size : {0, -64, 300}) {
            CHECK(
                Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaV2Native(
                    env, nullptr, bad_size, 0x54563335, 0, 3, reinterpret_cast<jfloatArray>(valid_tuning)) == nullptr &&
                    jni.exception_pending,
                "invalid size_px must throw IAE"
            );
            jni.clear_exception();
        }

        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaV2Native(
                env, nullptr, 64, 0x54563335, 0, 3, reinterpret_cast<jfloatArray>(short_tuning)) == nullptr &&
                jni.exception_pending,
            "short tuning array must throw IAE"
        );
        jni.clear_exception();

        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaV2Native(
                env, nullptr, 64, 0x54563335, 0, 3, reinterpret_cast<jfloatArray>(nan_tuning)) == nullptr &&
                jni.exception_pending,
            "NaN tuning float must throw IAE"
        );
        jni.clear_exception();

        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaV2Native(
                env, nullptr, 64, 0x54563335, 0, 3, reinterpret_cast<jfloatArray>(inf_tuning)) == nullptr &&
                jni.exception_pending,
            "+Inf tuning float must throw IAE"
        );
        jni.clear_exception();

        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaV2Native(
                env, nullptr, 64, 0x54563335, 0, 3, nullptr) == nullptr &&
                jni.exception_pending,
            "null tuning array must throw IAE"
        );
        jni.clear_exception();

        for (jint preset = 0; preset <= static_cast<jint>(TV_FOG_CLOUD_PRESET_GROUND_SHADOW_SUNLIGHT); ++preset) {
            jbyteArray tile = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaV2Native(
                env, nullptr, 64, 0x54563335, preset, 3, reinterpret_cast<jfloatArray>(valid_tuning));
            CHECK(tile != nullptr && !jni.exception_pending, "cloud v2 preset 0..19 must succeed at 64x64");
            const auto& bytes = reinterpret_cast<MockObj*>(tile)->bytes;
            CHECK(bytes.size() == static_cast<size_t>(64u) * 64u * 4u, "64x64 RGBA byte length");
            bool any_nonzero = false;
            for (jbyte b : bytes) {
                if (b != 0) {
                    any_nonzero = true;
                    break;
                }
            }
            const bool is_sunlight = (preset % 4) == 3;
            if (is_sunlight) {
                CHECK(!any_nonzero, "SUNLIGHT preset must be strictly zero");
            } else {
                CHECK(any_nonzero, "non-SUNLIGHT preset must emit visible pixels");
            }
            jni.release_ref(tile);
        }

        for (jint preset : {
                 static_cast<jint>(TV_FOG_CLOUD_PRESET_MACRO_ALABASTER),
                 static_cast<jint>(TV_FOG_CLOUD_PRESET_CROWN_ALABASTER),
                 static_cast<jint>(TV_FOG_CLOUD_PRESET_GROUND_SHADOW_ALABASTER),
             }) {
            jbyteArray tile704 = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaV2Native(
                env, nullptr, 704, 0x54563335, preset, 3, reinterpret_cast<jfloatArray>(valid_tuning));
            CHECK(tile704 != nullptr && !jni.exception_pending, "704x704 v2 tile must succeed");
            CHECK(
                reinterpret_cast<MockObj*>(tile704)->bytes.size() == static_cast<size_t>(704u) * 704u * 4u,
                "704x704 byte size"
            );
            jni.release_ref(tile704);
        }

        jbyteArray tile448 = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaV2Native(
            env, nullptr, 448, 0x54563336, static_cast<jint>(TV_FOG_CLOUD_PRESET_MICRO_OBSIDIAN), 3,
            reinterpret_cast<jfloatArray>(valid_tuning));
        CHECK(tile448 != nullptr && !jni.exception_pending, "448x448 micro v2 tile must succeed");
        CHECK(
            reinterpret_cast<MockObj*>(tile448)->bytes.size() == static_cast<size_t>(448u) * 448u * 4u,
            "448x448 byte size"
        );
        jni.release_ref(tile448);

        jni.inject_exception_on_set_region = true;
        jbyteArray fail_tile = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildCloudTileRgbaV2Native(
            env, nullptr, 64, 0x54563335, 0, 3, reinterpret_cast<jfloatArray>(valid_tuning));
        CHECK(fail_tile == nullptr && jni.exception_pending, "SetByteArrayRegion exception cleans local ref");
        jni.inject_exception_on_set_region = false;
        jni.clear_exception();

        jni.release_ref(reinterpret_cast<jobject>(valid_tuning));
        jni.release_ref(reinterpret_cast<jobject>(short_tuning));
        jni.release_ref(reinterpret_cast<jobject>(nan_tuning));
        jni.release_ref(reinterpret_cast<jobject>(inf_tuning));
    }

    // 18. World Multi-Pack Tile Router JNI security, bounds, border merge & concurrent destroy hygiene
    {
        // Build two tiny synthetic uncompressed PMTiles v3 files at (z=10, x=619, y=320)
        auto build_mvt = [](const std::string& layer_name, uint64_t fid, const std::string& k, const std::string& v) {
            std::vector<uint8_t> val_pb;
            append_pbf_str(val_pb, 1u, v);

            std::vector<uint8_t> fbuf;
            append_varint(fbuf, (1u << 3u) | 0u);
            append_varint(fbuf, fid);
            std::vector<uint8_t> tags = {0u, 0u};
            append_pbf_bytes(fbuf, 2u, tags);
            append_varint(fbuf, (3u << 3u) | 0u);
            append_varint(fbuf, 2u);
            std::vector<uint8_t> geom = {0x09u, 0x04u, 0x04u, 0x0au, 0x08u, 0x08u};
            append_pbf_bytes(fbuf, 4u, geom);

            std::vector<uint8_t> lbuf;
            append_varint(lbuf, (15u << 3u) | 0u);
            append_varint(lbuf, 2u);
            append_pbf_str(lbuf, 1u, layer_name);
            append_pbf_bytes(lbuf, 2u, fbuf);
            append_pbf_str(lbuf, 3u, k);
            append_pbf_bytes(lbuf, 4u, val_pb);
            append_varint(lbuf, (5u << 3u) | 0u);
            append_varint(lbuf, 4096u);

            std::vector<uint8_t> tile;
            append_pbf_bytes(tile, 3u, lbuf);
            return tile;
        };

        auto write_pmtiles = [](const std::string& path, uint64_t tid, const std::vector<uint8_t>& mvt) -> bool {
            std::vector<uint8_t> dir;
            append_varint(dir, 1u);
            append_varint(dir, tid);
            append_varint(dir, 1u);
            append_varint(dir, mvt.size());
            append_varint(dir, 1u);  // offset = 0 + 1

            std::vector<uint8_t> file;
            const char magic[8] = {'P', 'M', 'T', 'i', 'l', 'e', 's', 3};
            file.insert(file.end(), reinterpret_cast<const uint8_t*>(magic), reinterpret_cast<const uint8_t*>(magic) + 8);
            append_le_u64(file, 127u);
            append_le_u64(file, dir.size());
            append_le_u64(file, 127u + dir.size());
            append_le_u64(file, 0u);
            append_le_u64(file, 127u + dir.size());
            append_le_u64(file, 0u);
            append_le_u64(file, 127u + dir.size());
            append_le_u64(file, mvt.size());
            append_le_u64(file, 1u);
            append_le_u64(file, 1u);
            append_le_u64(file, 1u);
            file.push_back(1u);  // clustered
            file.push_back(1u);  // internal_comp = None
            file.push_back(1u);  // tile_comp = None
            file.push_back(1u);  // MVT
            file.push_back(7u);
            file.push_back(14u);
            while (file.size() < 127u) file.push_back(0u);
            file.insert(file.end(), dir.begin(), dir.end());
            file.insert(file.end(), mvt.begin(), mvt.end());

            FILE* f = std::fopen(path.c_str(), "wb");
            if (!f) return false;
            const bool ok = (std::fwrite(file.data(), 1u, file.size(), f) == file.size());
            std::fclose(f);
            return ok;
        };

        const std::string p_a = "/tmp/tv_jni_world_pack_a_" + std::to_string(static_cast<long>(::getpid())) + ".pmtiles";
        const std::string p_b = "/tmp/tv_jni_world_pack_b_" + std::to_string(static_cast<long>(::getpid())) + ".pmtiles";
        const uint64_t tid = zxy_to_tile_id(10u, 619u, 320u);
        CHECK(write_pmtiles(p_a, tid, build_mvt("transportation", 101u, "class", "cycleway")), "write JNI pmtiles A");
        CHECK(write_pmtiles(p_b, tid, build_mvt("transportation", 102u, "surface", "asphalt")), "write JNI pmtiles B");

        // Negative max_open_files throws IAE
        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterCreate(env, nullptr, -1) == 0 &&
                jni.exception_pending,
            "negative maxOpenFiles must throw IAE"
        );
        jni.clear_exception();

        const jlong handle =
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterCreate(env, nullptr, 8);
        CHECK(handle > 0 && !jni.exception_pending, "world router create failed");

        MockObj* ids = jni.alloc(MockObjKind::ObjectArray);
        MockObj* paths = jni.alloc(MockObjKind::ObjectArray);
        MockObj* bboxes = jni.alloc(MockObjKind::DoubleArray);
        MockObj* prios = jni.alloc(MockObjKind::IntArray);
        MockObj* flags = jni.alloc(MockObjKind::ByteArray);
        MockObj* out_gen = jni.alloc(MockObjKind::LongArray);
        out_gen->longs = {0};

        // Path traversal rejected with IAE
        ids->str_elements = {"bad"};
        paths->str_elements = {"/tmp/../etc/passwd"};
        bboxes->doubles = {37.0, 55.0, 38.0, 56.0};
        prios->ints = {10};
        flags->bytes = {1, 0};
        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterSetPacks(
                env, nullptr, handle,
                reinterpret_cast<jobjectArray>(ids),
                reinterpret_cast<jobjectArray>(paths),
                reinterpret_cast<jdoubleArray>(bboxes),
                reinterpret_cast<jintArray>(prios),
                reinterpret_cast<jbyteArray>(flags),
                reinterpret_cast<jlongArray>(out_gen)
            ) == static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG) && jni.exception_pending,
            "path traversal must throw IAE"
        );
        jni.clear_exception();

        // NaN bbox rejected with IAE
        paths->str_elements = {p_a};
        bboxes->doubles = {std::numeric_limits<double>::quiet_NaN(), 55.0, 38.0, 56.0};
        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterSetPacks(
                env, nullptr, handle,
                reinterpret_cast<jobjectArray>(ids),
                reinterpret_cast<jobjectArray>(paths),
                reinterpret_cast<jdoubleArray>(bboxes),
                reinterpret_cast<jintArray>(prios),
                reinterpret_cast<jbyteArray>(flags),
                reinterpret_cast<jlongArray>(out_gen)
            ) == static_cast<jint>(TV_WORLD_TILE_ERR_INVALID_ARG) && jni.exception_pending,
            "NaN bbox must throw IAE"
        );
        jni.clear_exception();

        // Valid 2-pack border setup (tile 10/619/320 covers ~[37.617, 55.578, 37.968, 55.776])
        ids->str_elements = {"ru-mow-moscow", "ru-mos-region"};
        paths->str_elements = {p_a, p_b};
        bboxes->doubles = {
            37.2, 55.4, 37.8, 55.9,
            37.8, 55.4, 38.5, 55.9,
        };
        prios->ints = {10, 5};
        flags->bytes = {1, 0, 1, 0};
        const jint set_rc = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterSetPacks(
            env, nullptr, handle,
            reinterpret_cast<jobjectArray>(ids),
            reinterpret_cast<jobjectArray>(paths),
            reinterpret_cast<jdoubleArray>(bboxes),
            reinterpret_cast<jintArray>(prios),
            reinterpret_cast<jbyteArray>(flags),
            reinterpret_cast<jlongArray>(out_gen)
        );
        CHECK(set_rc == static_cast<jint>(TV_WORLD_TILE_OK) && !jni.exception_pending && out_gen->longs[0] == 1,
              "2-pack JNI setPacks must succeed");
        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterGeneration(env, nullptr, handle) == 1,
            "JNI generation must be 1"
        );

        MockObj* out_meta = jni.alloc(MockObjKind::LongArray);
        out_meta->longs.assign(5u, 0);
        jbyteArray tile = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterGetTile(
            env, nullptr, handle, 10, 619, 320, reinterpret_cast<jlongArray>(out_meta)
        );
        CHECK(tile != nullptr && !jni.exception_pending, "JNI border merge getTile must return bytes");
        CHECK(out_meta->longs[0] == static_cast<jlong>(TV_WORLD_TILE_OK) &&
                  out_meta->longs[1] == 1 &&
                  out_meta->longs[2] == 0 &&
                  out_meta->longs[3] == 1 &&
                  out_meta->longs[4] == 2,
              "JNI border merge metadata mismatch");
        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterOpenFdCount(env, nullptr, handle) <= 8,
            "open FD count must respect cap"
        );
        jni.release_ref(tile);

        // z > 22 returns null + ERR_INVALID_ARG in out_meta (no crash)
        jbyteArray bad_z = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterGetTile(
            env, nullptr, handle, 23, 0, 0, reinterpret_cast<jlongArray>(out_meta)
        );
        CHECK(bad_z == nullptr && !jni.exception_pending &&
                  out_meta->longs[0] == static_cast<jlong>(TV_WORLD_TILE_ERR_INVALID_ARG),
              "z > 22 must fail cleanly");

        // Exception during SetByteArrayRegion cleans local ref cleanly
        jni.inject_exception_on_set_region = true;
        jbyteArray fail_tile = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterGetTile(
            env, nullptr, handle, 10, 619, 320, reinterpret_cast<jlongArray>(out_meta)
        );
        CHECK(fail_tile == nullptr && jni.exception_pending, "SetByteArrayRegion exception cleans local ref");
        jni.inject_exception_on_set_region = false;
        jni.clear_exception();

        // Double destroy is safe (0 UAF)
        Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterDestroy(env, nullptr, handle);
        Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_nativeWorldRouterDestroy(env, nullptr, handle);

        jni.release_ref(reinterpret_cast<jobject>(ids));
        jni.release_ref(reinterpret_cast<jobject>(paths));
        jni.release_ref(reinterpret_cast<jobject>(bboxes));
        jni.release_ref(reinterpret_cast<jobject>(prios));
        jni.release_ref(reinterpret_cast<jobject>(flags));
        jni.release_ref(reinterpret_cast<jobject>(out_gen));
        jni.release_ref(reinterpret_cast<jobject>(out_meta));
        std::remove(p_a.c_str());
        std::remove(p_b.c_str());
    }

    // 14b. Live GPU 3D Volumetric Fog SDF, 64^3 Noise LUT & float64 Frame Uniforms JNI hardening
    {
        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogVolumetricSdfAbiVersionNative(env, nullptr) == 1,
            "volumetric SDF ABI version == 1"
        );
        const jdouble w156 =
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogVolumetricDissolveWidthMetersNative(env, nullptr, 15.6);
        CHECK(w156 >= 95.0 && w156 <= 115.0, "volumetric dissolve width z15.6 in [95, 115] m");

        // Non-POT noise size throws IAE cleanly without leaking refs
        jbyteArray bad_lut =
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildVolumetricNoise3dRgba8Native(env, nullptr, 30, 0);
        CHECK(bad_lut == nullptr && jni.exception_pending, "non-POT 3D LUT size must throw IAE");
        jni.clear_exception();

        jbyteArray ok_lut =
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogBuildVolumetricNoise3dRgba8Native(env, nullptr, 16, 42);
        CHECK(ok_lut != nullptr && !jni.exception_pending, "16^3 3D LUT JNI build must succeed");
        CHECK(reinterpret_cast<MockObj*>(ok_lut)->bytes.size() == size_t{16} * 16u * 16u * 4u, "16^3 RGBA8 byte length");
        jni.release_ref(ok_lut);

        const jlong u_h = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionCreateNative(
            env, nullptr, static_cast<jint>(TV_FOG_UNION_STYLE_SHARP_HEX)
        );
        const jlong s_h = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfSessionCreateNative(env, nullptr);
        CHECK(u_h > 0 && s_h > 0 && !jni.exception_pending, "union and SDF session handles created");

        MockObj* c_ids = jni.alloc(MockObjKind::LongArray);
        MockObj* r7 = jni.alloc(MockObjKind::LongArray);
        MockObj* r8 = jni.alloc(MockObjKind::LongArray);
        MockObj* c_lats = jni.alloc(MockObjKind::DoubleArray);
        MockObj* c_lons = jni.alloc(MockObjKind::DoubleArray);
        c_ids->longs = {101};
        r7->longs = {11};
        r8->longs = {21};
        c_lats->doubles = {52.515};
        c_lons->doubles = {13.362};
        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetCellsNative(
                env, nullptr, u_h,
                reinterpret_cast<jlongArray>(c_ids),
                reinterpret_cast<jlongArray>(r7),
                reinterpret_cast<jlongArray>(r8),
                reinterpret_cast<jdoubleArray>(c_lats),
                reinterpret_cast<jdoubleArray>(c_lons)
            ) == static_cast<jint>(TV_FOG_OK),
            "setCells for SDF test"
        );

        MockObj* priv = jni.alloc(MockObjKind::DoubleArray);
        priv->doubles = {52.520, 13.372, 400.0};
        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetPrivacyCirclesNative(
                env, nullptr, u_h, reinterpret_cast<jdoubleArray>(priv)
            ) == static_cast<jint>(TV_FOG_OK),
            "setPrivacyCircles for SDF test"
        );

        MockObj* vp_sc = jni.alloc(MockObjKind::DoubleArray);
        vp_sc->doubles = {52.515, 13.362, 15.6, 55.0 * 3.141592653589793 / 180.0, 0.0, 0.6435011, 390.0, 844.0, 1.6};
        MockObj* vp_io = jni.alloc(MockObjKind::IntArray);
        vp_io->ints = {128, static_cast<jint>(TV_FOG_UNION_LOD_RES10)};
        MockObj* out_dm = jni.alloc(MockObjKind::DoubleArray);
        out_dm->doubles.assign(11u, 0.0);
        MockObj* out_lm = jni.alloc(MockObjKind::LongArray);
        out_lm->longs.assign(12u, 0);

        jshortArray sdf_tex =
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfBuildViewportR16fNative(
                env, nullptr, s_h, u_h,
                reinterpret_cast<jdoubleArray>(vp_sc),
                nullptr,
                reinterpret_cast<jintArray>(vp_io),
                nullptr,
                reinterpret_cast<jdoubleArray>(out_dm),
                reinterpret_cast<jlongArray>(out_lm)
            );
        CHECK(!sdf_tex && !jni.exception_pending && out_lm->longs[0] == TV_FOG_SDF_NEEDS_EXACT_M0 &&
              !out_lm->longs[1] && !out_lm->longs[5], "No unpaired center-only payload");
        uint64_t first{}, second{};
        CHECK(tv_rec_lat_lng_to_cell(52.515, 13.362, 10, &first) == TV_REC_OK &&
              tv_rec_lat_lng_to_cell(52.512, 13.368, 10, &second) == TV_REC_OK, "H3 test cells");
        c_ids->longs = {static_cast<jlong>(first)};
        CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetH3CellsNative(
            env, nullptr, u_h, reinterpret_cast<jlongArray>(c_ids)) == TV_FOG_OK, "exact union input");
        CellBoundary boundary{};
        CHECK(cellToBoundary(second, &boundary) == E_SUCCESS, "exact patch vertices");
        c_lats->doubles.clear();
        c_lons->doubles.clear();
        for (int i = 0; i < boundary.numVerts; ++i) {
            c_lats->doubles.push_back(boundary.verts[i].lat * traverse::adapters::fog::degrees);
            c_lons->doubles.push_back(boundary.verts[i].lng * traverse::adapters::fog::degrees);
        }
        sdf_tex = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfBuildViewportR16fNative(
            env, nullptr, s_h, u_h, reinterpret_cast<jdoubleArray>(vp_sc), nullptr,
            reinterpret_cast<jintArray>(vp_io), nullptr,
            reinterpret_cast<jdoubleArray>(out_dm), reinterpret_cast<jlongArray>(out_lm));
        CHECK(sdf_tex != nullptr && !jni.exception_pending, "SDF viewport R16F JNI build");
        CHECK(out_lm->longs[0] == static_cast<jlong>(TV_FOG_SDF_OK) &&
                  out_lm->longs[1] == 128 && out_lm->longs[2] == 128 &&
                  out_dm->doubles[0] > 52.516,
              "SDF viewport meta & [P1-10a] frustum trapezoid North shift");
        CHECK(reinterpret_cast<MockObj*>(sdf_tex)->shorts.size() == size_t{128} * 128u, "R16F texel count");
        jni.release_ref(sdf_tex);

        // [P0-7] Privacy Zone patch MUST return TV_FOG_SDF_NO_OP with null subrect!
        jshortArray priv_patch =
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfPatchUnlockedHexR16fNative(
                env, nullptr, s_h, u_h, 52.5202, 13.3722, nullptr, nullptr,
                reinterpret_cast<jdoubleArray>(out_dm),
                reinterpret_cast<jlongArray>(out_lm)
            );
        CHECK(priv_patch == nullptr && !jni.exception_pending &&
                  out_lm->longs[0] == static_cast<jlong>(TV_FOG_SDF_NO_OP) &&
                  out_lm->longs[9] == 0,
              "[P0-7] Privacy Zone JNI patch must return NO_OP");

        // Valid unlock outside Privacy Zone returns compact dirty sub-rect
        jshortArray ok_patch =
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfPatchUnlockedHexR16fNative(
                env, nullptr, s_h, u_h, 52.512, 13.368,
                reinterpret_cast<jdoubleArray>(c_lats), reinterpret_cast<jdoubleArray>(c_lons),
                reinterpret_cast<jdoubleArray>(out_dm),
                reinterpret_cast<jlongArray>(out_lm)
            );
        CHECK(ok_patch != nullptr && !jni.exception_pending &&
                  out_lm->longs[0] == static_cast<jlong>(TV_FOG_SDF_OK) &&
                  out_lm->longs[9] > 0 && out_lm->longs[10] > 0,
              "Valid JNI 1-hex patch must return dirty sub-rect");
        CHECK(reinterpret_cast<MockObj*>(ok_patch)->shorts.size() ==
                  static_cast<size_t>(out_lm->longs[9] * out_lm->longs[10]),
              "Dirty sub-rect short count matches width*height");
        jni.release_ref(ok_patch);

        // Injected SetShortArrayRegion exception cleans local ref cleanly (0 leaks!)
        jni.inject_exception_on_set_region = true;
        jshortArray exc_sdf =
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfBuildViewportR16fNative(
                env, nullptr, s_h, u_h,
                reinterpret_cast<jdoubleArray>(vp_sc),
                nullptr,
                reinterpret_cast<jintArray>(vp_io),
                nullptr,
                reinterpret_cast<jdoubleArray>(out_dm),
                reinterpret_cast<jlongArray>(out_lm)
            );
        CHECK(exc_sdf == nullptr && jni.exception_pending, "SetShortArrayRegion exception must clean local ref");
        jni.inject_exception_on_set_region = false;
        jni.clear_exception();

        auto check_unpublished = [&] {
            auto result = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfPatchUnlockedHexR16fNative(
                env, nullptr, s_h, u_h, 52.512, 13.368,
                reinterpret_cast<jdoubleArray>(c_lats), reinterpret_cast<jdoubleArray>(c_lons),
                reinterpret_cast<jdoubleArray>(out_dm), reinterpret_cast<jlongArray>(out_lm));
            return !result && !jni.exception_pending && out_lm->longs[0] != TV_FOG_SDF_OK &&
                   out_lm->longs[1] == 0 && out_lm->longs[9] == 0;
        };
        auto rebuild = [&] {
            return Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfBuildViewportR16fNative(
                env, nullptr, s_h, u_h, reinterpret_cast<jdoubleArray>(vp_sc), nullptr,
                reinterpret_cast<jintArray>(vp_io), nullptr,
                reinterpret_cast<jdoubleArray>(out_dm), reinterpret_cast<jlongArray>(out_lm));
        };
        CHECK(check_unpublished(), "Rejected update left a patchable JNI view");
        auto restored = rebuild();
        CHECK(restored != nullptr && !jni.exception_pending, "JNI grid recovery");
        jni.release_ref(restored);
        const auto other = Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionCreateNative(
            env, nullptr, static_cast<jint>(TV_FOG_UNION_STYLE_SHARP_HEX));
        CHECK(other > 0 && other != u_h, "independent second union");
        CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetPrivacyCirclesNative(
                  env, nullptr, other, reinterpret_cast<jdoubleArray>(priv)) == TV_FOG_OK, "second union mask");
        CHECK(!Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfPatchUnlockedHexR16fNative(
                  env, nullptr, s_h, other, 52.512, 13.368, reinterpret_cast<jdoubleArray>(c_lats), nullptr,
                  reinterpret_cast<jdoubleArray>(out_dm), reinterpret_cast<jlongArray>(out_lm)) &&
              jni.exception_pending, "foreign update rejected before C");
        jni.clear_exception();
        CHECK(check_unpublished(), "foreign JNI validation failure kept the previous source");
        restored = rebuild();
        CHECK(restored != nullptr && !jni.exception_pending, "restore after foreign JNI failure");
        jni.release_ref(restored);
        Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionDestroyNative(env, nullptr, other);
        CHECK(!Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfPatchUnlockedHexR16fNative(
                  env, nullptr, s_h, other, 52.512, 13.368, nullptr, nullptr,
                  reinterpret_cast<jdoubleArray>(out_dm), reinterpret_cast<jlongArray>(out_lm)) &&
              !jni.exception_pending && out_lm->longs[0] != TV_FOG_SDF_OK, "closed foreign union rejected");
        CHECK(check_unpublished(), "closed foreign union left an active grid");
        restored = rebuild();
        CHECK(restored != nullptr && !jni.exception_pending, "restore after closed foreign union");
        jni.release_ref(restored);
        jni.fail_short_copy = true;
        CHECK(!rebuild() && jni.exception_pending, "grid copy rejected after metadata");
        jni.clear_exception();
        jni.fail_short_copy = false;
        CHECK(check_unpublished(), "partial grid publication allowed a patch");
        restored = rebuild();
        CHECK(restored != nullptr && !jni.exception_pending, "JNI grid copy recovery");
        jni.release_ref(restored);
        jni.fail_short_copy = true;
        CHECK(!Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfPatchUnlockedHexR16fNative(
                  env, nullptr, s_h, u_h, 52.512, 13.368,
                reinterpret_cast<jdoubleArray>(c_lats), reinterpret_cast<jdoubleArray>(c_lons),
                  reinterpret_cast<jdoubleArray>(out_dm), reinterpret_cast<jlongArray>(out_lm)) &&
              jni.exception_pending, "dirty rect copy rejected after native mutation");
        jni.clear_exception();
        jni.fail_short_copy = false;
        CHECK(check_unpublished(), "missing dirty rect allowed a subsequent patch");
        restored = rebuild();
        CHECK(restored != nullptr && !jni.exception_pending, "JNI patch copy recovery");
        jni.release_ref(restored);
        priv->doubles.push_back(1.0);
        CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetPrivacyCirclesNative(
                  env, nullptr, u_h, reinterpret_cast<jdoubleArray>(priv)) == TV_FOG_ERR_INVALID_ARG &&
                  jni.exception_pending, "incomplete JNI zone rejected");
        jni.clear_exception();
        CHECK(check_unpublished(), "Rejected update left a patchable JNI view");
        CHECK(!rebuild() && out_lm->longs[0] != TV_FOG_SDF_OK, "incomplete mask blocks JNI rebuild");
        priv->doubles.clear();
        CHECK(Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionSetPrivacyCirclesNative(
                  env, nullptr, u_h, reinterpret_cast<jdoubleArray>(priv)) == TV_FOG_OK, "explicit JNI reset");
        restored = rebuild();
        CHECK(restored != nullptr && !jni.exception_pending, "JNI mask recovery");
        jni.release_ref(restored);

        out_lm->longs.resize(15);
        const auto paired = [&](int op) {
            return Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfPairNative(
                env, nullptr, s_h, u_h, op, static_cast<jlong>(second), reinterpret_cast<jdoubleArray>(vp_sc), nullptr,
                reinterpret_cast<jintArray>(vp_io), nullptr, reinterpret_cast<jdoubleArray>(out_dm),
                reinterpret_cast<jlongArray>(out_lm));
        };
        auto bytes = paired(0);
        CHECK(bytes && !jni.exception_pending && out_lm->longs[12] == 7 &&
              reinterpret_cast<MockObj*>(bytes)->bytes.size() > size_t{2} * 128 * 128, "paired geometry and grid");
        jni.release_ref(bytes);
        jni.inject_exception_on_set_region = true;
        CHECK(!paired(2) && jni.exception_pending, "pair copy failure");
        jni.inject_exception_on_set_region = false;
        jni.clear_exception();
        CHECK(!paired(1) && !out_lm->longs[5] && !out_lm->longs[12] && !paired(2), "failed pair revoked");
        bytes = paired(0);
        CHECK(bytes && !jni.exception_pending, "paired recovery");
        jni.release_ref(bytes);
        bytes = paired(2);
        CHECK(bytes && out_lm->longs[9] && out_lm->longs[12] == 14, "paired compact patch");
        jni.release_ref(bytes);

        // Frame uniforms + canonical C11 defaultTheme JNI query: Murmansk 69N z20 landscape [P0-9] + SDK Trap #3 degree rejection
        MockObj* cam_sc = jni.alloc(MockObjKind::DoubleArray);
        cam_sc->doubles = {68.97, 33.08, 20.0, 55.0 * 3.141592653589793 / 180.0, 0.0, 0.6435011, 844.0, 390.0, 12.5};
        MockObj* th_f = jni.alloc(MockObjKind::FloatArray);
        th_f->floats.assign(22u, 0.0f);
        MockObj* th_i = jni.alloc(MockObjKind::IntArray);
        th_i->ints.assign(5u, 0);
        Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogVolumetricThemeInitDefaultNative(
            env, nullptr, static_cast<jint>(TV_FOG_THEME_OBSIDIAN),
            reinterpret_cast<jfloatArray>(th_f),
            reinterpret_cast<jintArray>(th_i)
        );
        CHECK(!jni.exception_pending && std::abs(th_f->floats[20] - 0.72f) < 1e-5f,
              "fogVolumetricThemeInitDefaultNative Obsidian defaults");
        th_f->floats[19] = 0.10f;
        th_f->floats[20] = 0.95f;
        th_f->floats[21] = 0.50f;
        MockObj* ubo_out = jni.alloc(MockObjKind::FloatArray);
        ubo_out->floats.assign(72u, 0.0f);

        const jint ubo_st =
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogComputeVolumetricFrameUniformsNative(
                env, nullptr, nullptr,
                reinterpret_cast<jdoubleArray>(cam_sc),
                nullptr, nullptr,
                reinterpret_cast<jfloatArray>(th_f),
                reinterpret_cast<jintArray>(th_i),
                reinterpret_cast<jfloatArray>(ubo_out)
            );
        CHECK(ubo_st == static_cast<jint>(TV_FOG_SDF_OK) && !jni.exception_pending, "Murmansk JNI frame uniforms OK");
        CHECK(ubo_out->floats[7] < ubo_out->floats[2] && ubo_out->floats[52] >= 0.38f - 1e-5f && ubo_out->floats[53] <= 0.72f + 1e-5f,
              "[P0-9] Z_top < O_z and Stage 2 Obsidian caps");

        cam_sc->doubles[3] = 55.0; // SDK Trap #3: degrees!
        CHECK(
            Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogComputeVolumetricFrameUniformsNative(
                env, nullptr, nullptr,
                reinterpret_cast<jdoubleArray>(cam_sc),
                nullptr, nullptr,
                reinterpret_cast<jfloatArray>(th_f),
                reinterpret_cast<jintArray>(th_i),
                reinterpret_cast<jfloatArray>(ubo_out)
            ) == static_cast<jint>(TV_FOG_SDF_ERR_INVALID_ARG),
            "SDK Trap #3 degree pitch rejected in JNI"
        );

        // Double-destroy safety
        Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfSessionDestroyNative(env, nullptr, s_h);
        Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogSdfSessionDestroyNative(env, nullptr, s_h);
        Java_com_traverse_adapters_nativebridge_JvmJniNativeBridge_fogUnionDestroyNative(env, nullptr, u_h);

        jni.release_ref(reinterpret_cast<jobject>(c_ids));
        jni.release_ref(reinterpret_cast<jobject>(r7));
        jni.release_ref(reinterpret_cast<jobject>(r8));
        jni.release_ref(reinterpret_cast<jobject>(c_lats));
        jni.release_ref(reinterpret_cast<jobject>(c_lons));
        jni.release_ref(reinterpret_cast<jobject>(priv));
        jni.release_ref(reinterpret_cast<jobject>(vp_sc));
        jni.release_ref(reinterpret_cast<jobject>(vp_io));
        jni.release_ref(reinterpret_cast<jobject>(out_dm));
        jni.release_ref(reinterpret_cast<jobject>(out_lm));
        jni.release_ref(reinterpret_cast<jobject>(cam_sc));
        jni.release_ref(reinterpret_cast<jobject>(th_f));
        jni.release_ref(reinterpret_cast<jobject>(th_i));
        jni.release_ref(reinterpret_cast<jobject>(ubo_out));
    }

    // 15. Final hygiene audit: ZERO leaked JNI local references and ZERO pinned UTF buffers
    CHECK(jni.active_utf_pins == 0, "zero leaked UTF pins");
    CHECK(jni.live_refs.empty(), "zero leaked JNI local references");

    std::printf("test_jni_bridge: PASS (ASan/UBSan/TSan + HandleRegistry race + android-jni-security audit clean)\n");
    return EXIT_SUCCESS;
}

int main() {
    try {
        return run_jni_tests();
    } catch (const std::exception& e) {
        std::fprintf(stderr, "FAIL: uncaught exception: %s\n", e.what());
        return EXIT_FAILURE;
    }
}
