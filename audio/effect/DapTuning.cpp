/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#define LOG_TAG "DapEffect"

#include "DapTuning.h"

#include <cstring>
#include <map>
#include <sstream>
#include <string>

#include <log/log.h>
#include <tinyxml2.h>

using tinyxml2::XMLElement;

namespace {

using Names = std::map<std::string, std::string>;
using Values = std::vector<int32_t>;

constexpr char kFile[] = "/vendor/etc/dolby/dax-default.xml";

// Dynamic
constexpr char kProfile[] = "0";

struct Endpoint {
    const char* type;
    const char* tuning;
    int32_t outputMode;
    std::vector<int32_t> devices;
};

const std::vector<Endpoint> kEndpoints = {
        {"speaker", "default_internal_speaker", 0, {0x2}},
        {"headphone", "default_headphone", 1, {0x8, 0x80, 0x4000}},
        {"other", "default_hdmi", 2, {0x400}},
};

const Names kProfileValues = {
        {"ieq-amount", "iea"},
        {"ieq-enable", "ieon"},
        {"mi-adaptive-virtualizer-steering-enable", "mave"},
        {"mi-dv-leveler-steering-enable", "mdle"},
        {"mi-ieq-steering-enable", "miee"},
        {"mi-surround-compressor-steering-enable", "msce"},
        {"reverb-suppression-amount", "rvsa"},
        {"reverb-suppression-enable", "rvse"},
        {"volume-modeler-enable", "dvme"},
};

const Names kEndpointValues = {
        {"bass-enhancer-enable", "beon"},
        {"calibration-boost", "plb"},
        {"dialog-enhancer-amount", "dea"},
        {"dialog-enhancer-ducking", "ded"},
        {"dialog-enhancer-enable", "deon"},
        {"graphic-equalizer-enable", "geon"},
        {"headphone-virtualizer-steerer-source-distance", "vssd"},
        {"hearing-protection-attenuation-attack-time", "hpaa"},
        {"hearing-protection-attenuation-release-time", "hpar"},
        {"hearing-protection-enable", "hpon"},
        {"hearing-protection-rms-attenuation-target", "hpat"},
        {"hearing-protection-rms-averaging-time-win-len", "hptw"},
        {"ieq-amount", "iea"},
        {"ieq-enable", "ieon"},
        {"mi-virtualizer-binaural-steering-enable", "mvbe"},
        {"peak-value", "dplp"},
        {"surround-boost", "dsb"},
        {"surround-decoder-enable", "ngon"},
        {"virtualizer-start-band", "svsb"},
        {"volmax-boost", "vmb"},
        {"volume-leveler-amount", "dvla"},
        {"volume-leveler-enable", "dvle"},
        {"volume-leveler-in-target", "dvli"},
        {"volume-leveler-out-target", "dvlo"},
};

const Names kTuningValues = {
        {"audio-optimizer-enable", "aoon"},
        {"bass-enhancer-boost", "beb"},
        {"bass-enhancer-cutoff-frequency", "becf"},
        {"bass-enhancer-width", "bew"},
        {"bass-mbdrc-enable", "bmde"},
        {"complex-equalizer-enable", "ceon"},
        {"height-filter-mode", "dhfm"},
        {"regulator-distortion-slope", "ards"},
        {"regulator-enable", "aron"},
        {"regulator-overdrive", "arod"},
        {"regulator-sibilance-suppress-enable", "rsse"},
        {"regulator-speaker-dist-enable", "arde"},
        {"regulator-timbre-preservation", "artp"},
        {"virtual-bass-blend-linear-gain", "vbbg"},
        {"virtual-bass-compressor-tuning", "vbct"},
        {"virtual-bass-harmgains", "vbhm"},
        {"virtual-bass-hybgains", "vbhb"},
        {"virtual-bass-mix-frequency", "vbmx"},
        {"virtual-bass-overall-gain", "vbog"},
        {"virtual-bass-rolloff-gain", "vbrg"},
        {"virtual-bass-slope-gain", "vbsg"},
        {"virtualizer-front-speaker-angle", "dfsa"},
        {"virtualizer-height-speaker-angle", "dhsa"},
        {"virtualizer-surround-speaker-angle", "dsa"},
        {"volume-leveler-compressor-enable", "dvlc"},
        {"volume-modeler-calibration", "dvmc"},
};

int32_t parseInt(const std::string& value) {
    if (value == "true") return 1;
    if (value == "false") return 0;
    return std::stoi(value);
}

Values parse(const char* value) {
    Values result;
    std::istringstream stream(value);
    for (std::string part; std::getline(stream, part, ',');) {
        result.push_back(parseInt(part));
    }
    return result;
}

const XMLElement* getChild(const XMLElement* parent, const char* tag) {
    return parent != nullptr ? parent->FirstChildElement(tag) : nullptr;
}

const XMLElement* findChild(const XMLElement* parent, const char* tag, const char* id) {
    for (auto child = getChild(parent, tag); child; child = child->NextSiblingElement(tag)) {
        if (child->Attribute("id", id)) return child;
    }
    return nullptr;
}

Values getValue(const XMLElement* parent, const char* tag) {
    auto child = getChild(parent, tag);
    const char* value = child != nullptr ? child->Attribute("value") : nullptr;
    return value != nullptr ? parse(value) : Values();
}

bool isEnabled(const XMLElement* parent, const char* tag) {
    return getValue(parent, tag) == Values{1};
}

void append(Values* values, const Values& other) {
    values->insert(values->end(), other.begin(), other.end());
}

Values getAttributes(const XMLElement* element, const std::vector<const char*>& names) {
    Values result;
    for (const char* name : names) {
        result.push_back(element->IntAttribute(name));
    }
    return result;
}

/** Returns the values of all rows, one column after another. */
Values getColumns(const XMLElement* parent, const char* tag, const std::vector<const char*>& names,
                  int32_t* count) {
    Values result;
    for (const char* name : names) {
        *count = 0;
        for (auto row = getChild(parent, tag); row; row = row->NextSiblingElement(tag)) {
            result.push_back(parseInt(row->Attribute(name)));
            ++*count;
        }
    }
    return result;
}

Values getBands(const XMLElement* parent, const char* tag, const std::vector<const char*>& names) {
    int32_t count;
    Values columns = getColumns(parent, tag, names, &count);
    columns.insert(columns.begin(), count);
    return columns;
}

const XMLElement* findPreset(const XMLElement* root, const char* id, const char* type) {
    for (auto preset = getChild(root, "preset"); preset;
         preset = preset->NextSiblingElement("preset")) {
        if (preset->Attribute("id", id) && preset->Attribute("type", type)) {
            return getChild(preset, "data");
        }
    }
    return nullptr;
}

const XMLElement* findTuning(const XMLElement* root, const char* device) {
    for (auto tuning = getChild(root, "tuning"); tuning;
         tuning = tuning->NextSiblingElement("tuning")) {
        if (findChild(tuning, "device_id", device) != nullptr) return tuning;
    }
    return nullptr;
}

void addValues(std::map<std::string, Values>* values, const XMLElement* parent,
               const Names& names) {
    for (const auto& [tag, name] : names) {
        Values value = getValue(parent, tag.c_str());
        if (!value.empty()) (*values)[name] = value;
    }
}

int32_t getId(const std::string& name) {
    int32_t id = 0;
    memcpy(&id, name.data(), std::min(name.size(), sizeof(id)));
    return id;
}

std::map<std::string, Values> getEndpointValues(const XMLElement* root, const Endpoint& endpoint,
                                                bool isV2) {
    auto profile = findChild(root, "profile", kProfile);
    auto profileData = getChild(profile, "data");
    auto endpointData = findChild(profileData, "endpoint_type", endpoint.type);
    auto tuning = findTuning(root, endpoint.tuning);
    auto tuningData = getChild(tuning, "data");
    if (endpointData == nullptr || tuningData == nullptr) return {};

    std::map<std::string, Values> values;
    addValues(&values, profileData, kProfileValues);
    addValues(&values, endpointData, kEndpointValues);
    addValues(&values, tuningData, kTuningValues);

    const bool isSpeaker = endpoint.outputMode == 0;
    const bool isMono = isV2 && isSpeaker && tuning->BoolAttribute("mono_device");
    const int32_t virtualizer = !isMono && isEnabled(endpointData, "virtualizer-enable");
    Values& outputMode = values["dom"];
    outputMode = {virtualizer, endpoint.outputMode, isSpeaker ? 1 : 2};
    if (isSpeaker) {
        auto matrix = getChild(getChild(tuningData, "output-mode"), "mix_matrix");
        for (auto element = getChild(matrix, "element"); element;
             element = element->NextSiblingElement("element")) {
            append(&outputMode, parse(element->Attribute("value")));
        }
    }

    Values& stress = values["arsa"];
    stress = getValue(tuningData, "regulator-stress-amount");
    if (isV2) {
        stress.insert(stress.begin(), 2);
        values["drcm"] = {0};
        values["mdee"] = values["deon"];
    } else {
        values["vbon"] = {1};
    }

    values["vbm"] = isEnabled(endpointData, "virtual-bass-process-enable")
                            ? getValue(tuningData, "virtual-bass-mode")
                            : Values{0};
    values["vbmf"] = getAttributes(getChild(tuningData, "virtual-bass-mix-freqs"),
                                   {"frequency_low", "frequency_high"});
    values["vbsf"] = getAttributes(getChild(tuningData, "virtual-bass-src-freqs"),
                                   {"frequency_low", "frequency_high"});
    values["vbhg"] = getAttributes(getChild(tuningData, "virtual-bass-subgains"),
                                   {"harmonic_2", "harmonic_3", "harmonic_4"});

    auto optimizer = getChild(tuningData, "audio-optimizer-bands");
    int32_t count;
    values["vcbf"] = getColumns(optimizer, "band_optimizer", {"frequency"}, &count);
    values["aobs"] = {count, 2};
    append(&values["aobs"], getColumns(optimizer, "band_optimizer",
                                       {"frequency", "gain_left", "gain_right"}, &count));
    values["arbs"] = getBands(getChild(tuningData, "regulator-tuning"), "band_regulator",
                              {"frequency", "threshold_low", "threshold_high", "isolated_band"});

    auto include = getChild(endpointData, "include");
    if (include == nullptr) include = getChild(profile, "include");
    auto preset = findPreset(root, include->Attribute("preset"), "ieq");
    values["iebs"] = getBands(getChild(preset, "ieq-bands"), "band_ieq", {"frequency", "target"});
    preset = findPreset(root, "0", "geq");
    values["gebs"] = getBands(getChild(preset, "graphic-equalizer-bands"), "band_geq",
                              {"frequency", "gain"});

    if (values["ceon"] == Values{1}) {
        Values left = getValue(tuningData, "complex-equalizer-tuning-left");
        Values& equalizer = values["ceqt"];
        equalizer = {2, static_cast<int32_t>(left.size())};
        append(&equalizer, left);
        append(&equalizer, getValue(tuningData, "complex-equalizer-tuning-right"));
    }

    return values;
}

}  // namespace

DapTuning::DapTuning() {
    tinyxml2::XMLDocument document;
    if (document.LoadFile(kFile) != tinyxml2::XML_SUCCESS) {
        ALOGE("Failed to load %s: %s", kFile, document.ErrorStr());
        return;
    }

    auto root = document.RootElement();
    auto profileData = getChild(findChild(root, "profile", kProfile), "data");
    // Only the newer version of the effect has it
    mNeedsVolume = getChild(profileData, "drc-metadata") != nullptr;

    for (const auto& endpoint : kEndpoints) {
        const auto values = getEndpointValues(root, endpoint, mNeedsVolume);
        if (values.empty()) {
            ALOGE("No values for %s", endpoint.type);
            continue;
        }
        for (int32_t device : endpoint.devices) {
            Values data = {device, static_cast<int32_t>(values.size())};
            for (const auto& [name, value] : values) {
                append(&data, {device, getId(name), static_cast<int32_t>(value.size())});
                append(&data, value);
            }
            mValues.push_back(std::move(data));
        }
    }
}
