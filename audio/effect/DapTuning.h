/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#pragma once

#include <cstdint>
#include <vector>

/** Converts the tuning file to parameter values of the effect. */
class DapTuning {
  public:
    DapTuning();

    bool isValid() const { return !mValues.empty(); }

    /** Whether the effect has to know the playback volume to not work against it. */
    bool needsVolume() const { return mNeedsVolume; }

    /** One set per output: device, count, then device, id, length and values of each parameter. */
    const std::vector<std::vector<int32_t>>& getValues() const { return mValues; }

  private:
    std::vector<std::vector<int32_t>> mValues;
    bool mNeedsVolume = false;
};
