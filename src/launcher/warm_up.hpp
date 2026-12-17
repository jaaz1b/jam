#pragma once

// Jam: what makes the first start of Apple Music after a sign-in quicker, done by the launcher Windows runs at sign-in
// (--register), which then ends.

#include <cstdint>
#include <filesystem>
#include <vector>

#include "../core/journal.hpp"

namespace ampify::launcher {

// The files of Apple Music's package worth reading ahead: its programs, libraries and interface resources, the largest
// first, at most `maxBytes` in all. Nothing under a folder that cannot be listed.
struct WarmFile {
    std::filesystem::path path;
    std::uintmax_t bytes = 0;
};
std::vector<WarmFile> FilesToWarm(const std::filesystem::path& package, std::uintmax_t maxBytes);

// Reads those files once, at Windows' background priority (disk, processor and memory), so Windows keeps them in its
// file cache, which it gives up as soon as anything else needs the memory. Nothing is changed or kept open.
// `stop`, when set, ends the reading (an install that replaces the launcher).
void WarmAppleMusic(ampify::Journal& journal, const std::filesystem::path& package, void* stop);

// Starts Apple Music and asks Jam's kernel in it to hide the window in the notification area (kPrelaunchEvent).
void PrelaunchAppleMusic(ampify::Journal& journal);

}  // namespace ampify::launcher
