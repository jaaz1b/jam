#pragma once

// Jam: what makes Apple Music itself answer faster, inside its own processes only. No code is patched and no protected
// module is touched: like every other hook, these go through hook.hpp.
//
// speed.motion = instant (the default): Apple Music and WinUI are told that Windows' animation effects are off, as when
// the person turns them off for the whole PC. Pages, menus and panes then change at once instead of sliding and fading,
// and animations that never end stop asking the graphics card for a new frame. Everything else on the PC keeps its own.
//
// speed.power = full (the default): Windows may not slow the process down to save power (EcoQoS), and the start runs at a
// slightly raised priority for its first seconds, then back at the normal one.

#include "../core/journal.hpp"

namespace ampify::win {

struct SpeedChoices {
    bool instantMotion = false;
    bool fullPower = false;
};

// Once per process, as early as possible: WinUI reads the animation setting when it starts. `interface` is true in
// AppleMusic.exe. The hooks are put in place even while speed.motion is off, so that the setting can change live.
void InstallSpeed(Journal& journal, const SpeedChoices& choices, bool interfaceProcess);

// The setting changed while Apple Music runs. Any thread.
void SetInstantMotion(bool instant, Journal& journal);

// Writes who asked for the animation setting since the start, for the log. Any thread.
void LogSpeed(Journal& journal);

}  // namespace ampify::win
