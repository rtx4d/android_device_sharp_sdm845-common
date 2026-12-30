/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#define LOG_TAG "audio_amplifier"

#include <cutils/str_parms.h>
#include <dlfcn.h>
#include <errno.h>
#include <hardware/audio_amplifier.h>
#include <log/log.h>
#include <stdlib.h>
#include <string.h>

#define AUDIO_HAL_PATH "/vendor/lib/hw/audio.primary.sdm845.so"

#define DOLBY_PARAMETER "dolby-enable"

#define ACDB_ID_SPEAKER 14
#define ACDB_ID_SPEAKER_DOLBY 180

typedef struct sharp_device {
    amplifier_device_t device;
    void* hal;
    int speaker;
    int (*set_snd_device_acdb_id)(int snd_device, unsigned int acdb_id);
} sharp_device_t;

static int amp_set_parameters(amplifier_device_t* device, struct str_parms* parms) {
    sharp_device_t* dev = (sharp_device_t*)device;
    char value[8];

    if (str_parms_get_str(parms, DOLBY_PARAMETER, value, sizeof(value)) < 0) {
        return 0;
    }

    return dev->set_snd_device_acdb_id(
            dev->speaker, !strcmp(value, "on") ? ACDB_ID_SPEAKER_DOLBY : ACDB_ID_SPEAKER);
}

static int amp_dev_close(hw_device_t* device) {
    sharp_device_t* dev = (sharp_device_t*)device;

    if (dev) {
        dlclose(dev->hal);
        free(dev);
    }

    return 0;
}

static int amp_module_open(const hw_module_t* module, const char* name, hw_device_t** device) {
    int (*get_snd_device_index)(const char* name);

    if (strcmp(name, AMPLIFIER_HARDWARE_INTERFACE)) {
        ALOGE("%s: %s is not an amplifier interface", __func__, name);
        return -EINVAL;
    }

    sharp_device_t* dev = calloc(1, sizeof(*dev));
    if (!dev) {
        return -ENOMEM;
    }

    dev->hal = dlopen(AUDIO_HAL_PATH, RTLD_NOW | RTLD_NOLOAD);
    if (!dev->hal) {
        ALOGE("%s: %s", __func__, dlerror());
        goto error;
    }

    get_snd_device_index = dlsym(dev->hal, "platform_get_snd_device_index");
    dev->set_snd_device_acdb_id = dlsym(dev->hal, "platform_set_snd_device_acdb_id");
    if (!get_snd_device_index || !dev->set_snd_device_acdb_id) {
        ALOGE("%s: %s", __func__, dlerror());
        goto error;
    }

    dev->speaker = get_snd_device_index("SND_DEVICE_OUT_SPEAKER");
    if (dev->speaker < 0) {
        ALOGE("%s: No speaker device", __func__);
        goto error;
    }

    dev->device.common.tag = HARDWARE_DEVICE_TAG;
    dev->device.common.module = (hw_module_t*)module;
    dev->device.common.version = AMPLIFIER_DEVICE_API_VERSION_CURRENT;
    dev->device.common.close = amp_dev_close;
    dev->device.set_parameters = amp_set_parameters;

    *device = &dev->device.common;
    return 0;

error:
    if (dev->hal) {
        dlclose(dev->hal);
    }
    free(dev);
    return -ENODEV;
}

static struct hw_module_methods_t hal_module_methods = {
        .open = amp_module_open,
};

amplifier_module_t HAL_MODULE_INFO_SYM = {
        .common =
                {
                        .tag = HARDWARE_MODULE_TAG,
                        .module_api_version = AMPLIFIER_MODULE_API_VERSION_0_1,
                        .hal_api_version = HARDWARE_HAL_API_VERSION,
                        .id = AMPLIFIER_HARDWARE_MODULE_ID,
                        .name = "Sharp sdm845 audio amplifier HAL",
                        .author = "The LineageOS Project",
                        .methods = &hal_module_methods,
                },
};
