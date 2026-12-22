/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#define LOG_TAG "DapEffect"

#include <algorithm>
#include <iterator>
#include <string>
#include <vector>

#include <dlfcn.h>
#include <errno.h>
#include <hardware/audio_effect.h>
#include <log/log.h>
#include <string.h>

#include "DapTuning.h"

namespace {

#ifdef __LP64__
constexpr char kLibrary[] = "/vendor/lib64/soundfx/libswdap.so";
#else
constexpr char kLibrary[] = "/vendor/lib/soundfx/libswdap.so";
#endif

constexpr int32_t kParamValues = 0;
constexpr int32_t kParamPregain = 16;
constexpr int32_t kParamBypass = 18;

struct Context {
    const effect_interface_s* itfe;
    effect_handle_t effect;
};

const audio_effect_library_t* getLibrary() {
    static const audio_effect_library_t* library = []() -> const audio_effect_library_t* {
        void* handle = dlopen(kLibrary, RTLD_NOW);
        if (handle == nullptr) {
            ALOGE("Failed to load %s: %s", kLibrary, dlerror());
            return nullptr;
        }
        return static_cast<const audio_effect_library_t*>(
                dlsym(handle, AUDIO_EFFECT_LIBRARY_INFO_SYM_AS_STR));
    }();
    return library;
}

const DapTuning& getTuning() {
    static const DapTuning tuning;
    return tuning;
}

int setParameter(effect_handle_t effect, int32_t id, const void* value, uint32_t size) {
    std::vector<uint32_t> data((sizeof(effect_param_t) + sizeof(id) + size + 3) / 4);
    auto param = reinterpret_cast<effect_param_t*>(data.data());
    param->psize = sizeof(id);
    param->vsize = size;
    memcpy(param->data, &id, sizeof(id));
    memcpy(param->data + sizeof(id), value, size);

    int32_t reply = 0;
    uint32_t replySize = sizeof(reply);
    int status = (*effect)->command(effect, EFFECT_CMD_SET_PARAM,
                                    sizeof(effect_param_t) + sizeof(id) + size, param, &replySize,
                                    &reply);
    if (status == 0) {
        status = reply;
    }
    ALOGE_IF(status != 0, "Failed to set parameter %d: %d", id, status);
    return status;
}

void applyTuning(effect_handle_t effect) {
    const DapTuning& tuning = getTuning();
    if (tuning.needsVolume()) {
        const int32_t bypass = 0;
        setParameter(effect, kParamBypass, &bypass, sizeof(bypass));
    }
    for (const auto& values : tuning.getValues()) {
        setParameter(effect, kParamValues, values.data(), values.size() * sizeof(values[0]));
    }
}

int32_t dapProcess(effect_handle_t self, audio_buffer_t* in, audio_buffer_t* out) {
    effect_handle_t effect = reinterpret_cast<Context*>(self)->effect;
    return (*effect)->process(effect, in, out);
}

int32_t dapCommand(effect_handle_t self, uint32_t code, uint32_t size, void* data,
                   uint32_t* replySize, void* reply) {
    effect_handle_t effect = reinterpret_cast<Context*>(self)->effect;
    int32_t status = (*effect)->command(effect, code, size, data, replySize, reply);

    if (code == EFFECT_CMD_INIT && status == 0) {
        applyTuning(effect);
    } else if (code == EFFECT_CMD_SET_VOLUME && data != nullptr && size >= 2 * sizeof(uint32_t) &&
               getTuning().needsVolume()) {
        const auto volume = static_cast<const uint32_t*>(data);
        const uint32_t pregain = std::max(volume[0], volume[1]);
        if (pregain != 0) {
            setParameter(effect, kParamPregain, &pregain, sizeof(pregain));
        }
    }

    return status;
}

int32_t dapGetDescriptor(effect_handle_t self, effect_descriptor_t* descriptor) {
    effect_handle_t effect = reinterpret_cast<Context*>(self)->effect;
    return (*effect)->get_descriptor(effect, descriptor);
}

constexpr effect_interface_s kInterface = {
        .process = dapProcess,
        .command = dapCommand,
        .get_descriptor = dapGetDescriptor,
        .process_reverse = nullptr,
};

int32_t createEffect(const effect_uuid_t* uuid, int32_t sessionId, int32_t ioId,
                     effect_handle_t* handle) {
    const audio_effect_library_t* library = getLibrary();
    if (library == nullptr || !getTuning().isValid()) {
        return -ENODEV;
    }
    if (handle == nullptr) {
        return -EINVAL;
    }

    effect_handle_t effect;
    int32_t status = library->create_effect(uuid, sessionId, ioId, &effect);
    if (status != 0) {
        return status;
    }

    *handle = reinterpret_cast<effect_handle_t>(new Context{&kInterface, effect});
    return 0;
}

int32_t releaseEffect(effect_handle_t handle) {
    if (handle == nullptr) {
        return -EINVAL;
    }
    auto context = reinterpret_cast<Context*>(handle);
    int32_t status = getLibrary()->release_effect(context->effect);
    delete context;
    return status;
}

int32_t getDescriptor(const effect_uuid_t* uuid, effect_descriptor_t* descriptor) {
    const audio_effect_library_t* library = getLibrary();
    return library != nullptr ? library->get_descriptor(uuid, descriptor) : -ENODEV;
}

}  // namespace

extern "C" __attribute__((visibility("default"))) audio_effect_library_t
        AUDIO_EFFECT_LIBRARY_INFO_SYM = {
                .tag = AUDIO_EFFECT_LIBRARY_TAG,
                .version = EFFECT_LIBRARY_API_VERSION,
                .name = "DAP",
                .implementor = "The LineageOS Project",
                .create_effect = createEffect,
                .release_effect = releaseEffect,
                .get_descriptor = getDescriptor,
};
