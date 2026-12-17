#include "speed.hpp"

#include <windows.h>

#include <inspectable.h>
#include <roapi.h>
#include <winstring.h>

#include <atomic>
#include <chrono>
#include <cstdint>
#include <iterator>
#include <string>
#include <thread>

#include "hook.hpp"

namespace ampify::win {

namespace {

std::atomic<bool> g_instant{false};
std::atomic<uint32_t> g_systemAsked{0};    // SystemParametersInfo(SPI_GETCLIENTAREAANIMATION) answered "off"
std::atomic<uint32_t> g_settingsAsked{0};  // UISettings.AnimationsEnabled answered "off"

using SystemParameters = BOOL(WINAPI*)(UINT, UINT, PVOID, UINT);
SystemParameters g_system = nullptr;
void* g_systemReplaced[4] = {};  // what each import table entry held, which hook.hpp gives back; never called

BOOL WINAPI AnswerSystemParameters(UINT action, UINT parameter, PVOID value, UINT flags) {
    if (action == SPI_GETCLIENTAREAANIMATION && value && g_instant.load(std::memory_order_relaxed)) {
        g_systemAsked.fetch_add(1, std::memory_order_relaxed);
        *static_cast<BOOL*>(value) = FALSE;
        return TRUE;
    }
    return g_system(action, parameter, value, flags);
}

// Windows.UI.ViewManagement.IUISettings: the six methods of IInspectable, HandPreference, CursorSize, ScrollBarSize,
// ScrollBarArrowSize, ScrollBarThumbBoxSize, MessageDuration, then AnimationsEnabled.
constexpr size_t kAnimationsEnabledSlot = 12;
constexpr IID kUiSettingsId = {0x85361600, 0x1c63, 0x4627, {0xbc, 0xb1, 0x3a, 0x89, 0xe0, 0xbc, 0x9c, 0x55}};
using AnimationsEnabled = HRESULT(STDMETHODCALLTYPE*)(IUnknown*, boolean*);
AnimationsEnabled g_animationsEnabled = nullptr;

HRESULT STDMETHODCALLTYPE AnswerAnimationsEnabled(IUnknown* settings, boolean* value) {
    if (value && g_instant.load(std::memory_order_relaxed)) {
        g_settingsAsked.fetch_add(1, std::memory_order_relaxed);
        *value = 0;
        return S_OK;
    }
    return g_animationsEnabled(settings, value);
}

// Every UISettings of this process shares one method table. combase is loaded by hand: the kernel links no WinRT here.
std::string HookUiSettings() {
    HMODULE combase = LoadLibraryExW(L"combase.dll", nullptr, LOAD_LIBRARY_SEARCH_SYSTEM32);
    if (!combase) return "combase.dll missing";
    auto initialize = reinterpret_cast<decltype(&RoInitialize)>(GetProcAddress(combase, "RoInitialize"));
    auto uninitialize = reinterpret_cast<decltype(&RoUninitialize)>(GetProcAddress(combase, "RoUninitialize"));
    auto activate = reinterpret_cast<decltype(&RoActivateInstance)>(GetProcAddress(combase, "RoActivateInstance"));
    auto reference = reinterpret_cast<decltype(&WindowsCreateStringReference)>(
        GetProcAddress(combase, "WindowsCreateStringReference"));
    if (!initialize || !uninitialize || !activate || !reference) return "combase.dll lacks a function";

    const HRESULT apartment = initialize(RO_INIT_MULTITHREADED);
    std::string failure = "Windows.UI.ViewManagement.UISettings not available";
    constexpr wchar_t kClass[] = L"Windows.UI.ViewManagement.UISettings";
    HSTRING_HEADER header{};
    HSTRING name = nullptr;
    IInspectable* object = nullptr;
    if (SUCCEEDED(reference(kClass, static_cast<UINT32>(std::size(kClass) - 1), &header, &name)) &&
        SUCCEEDED(activate(name, &object)) && object) {
        IUnknown* settings = nullptr;
        if (SUCCEEDED(object->QueryInterface(kUiSettingsId, reinterpret_cast<void**>(&settings))) && settings) {
            // The slot must answer what Windows itself says, or it is not the method expected and nothing is hooked.
            void** entry = VtableEntry(settings, kAnimationsEnabledSlot);
            BOOL windows = FALSE;
            g_system(SPI_GETCLIENTAREAANIMATION, 0, &windows, 0);
            boolean answered = 0xFF;
            const HRESULT asked = reinterpret_cast<AnimationsEnabled>(*entry)(settings, &answered);
            if (FAILED(asked) || (answered != 0) != (windows != FALSE) || answered > 1) {
                failure = "UISettings.AnimationsEnabled not recognized";
            } else {
                failure.clear();
                HookVtableEntry(entry, reinterpret_cast<void*>(&AnswerAnimationsEnabled),
                                reinterpret_cast<void**>(&g_animationsEnabled), failure);
            }
            settings->Release();
        }
        object->Release();
    }
    // The class's DLL stays loaded: its method table is the one replaced, and Apple Music uses it too.
    if (SUCCEEDED(apartment) && !failure.empty()) uninitialize();
    return failure;
}

void InstallMotion(Journal& journal) {
    g_system = reinterpret_cast<SystemParameters>(GetProcAddress(GetModuleHandleW(L"user32.dll"), "SystemParametersInfoW"));
    if (!g_system) {
        journal.Write("Speed: SystemParametersInfoW missing, Apple Music keeps its animations");
        return;
    }
    // The names under which Windows' and WinUI's own modules import it.
    constexpr const char* kModules[] = {"USER32.dll", "api-ms-win-ntuser-sysparams-l1-1-0.dll",
                                        "ext-ms-win-ntuser-misc-l1-1-0.dll", "ext-ms-win-ntuser-sysparams-ext-l1-1-0.dll"};
    static_assert(std::size(kModules) == std::size(g_systemReplaced));
    size_t hooked = 0;
    for (size_t i = 0; i < std::size(kModules); i++) {
        hooked += HookImportFromNowOn(kModules[i], "SystemParametersInfoW", reinterpret_cast<void*>(&AnswerSystemParameters),
                                      &g_systemReplaced[i]);
    }
    const std::string failure = HookUiSettings();
    journal.Write("Speed: animations " + std::string(g_instant ? "skipped (speed.motion = instant)" : "as Apple Music has them") +
                  ", " + std::to_string(hooked) + " import(s) hooked" +
                  (failure.empty() ? ", UISettings hooked" : ", UISettings not hooked: " + failure));
}

void InstallPower(Journal& journal, bool interfaceProcess) {
    PROCESS_POWER_THROTTLING_STATE state{};
    state.Version = PROCESS_POWER_THROTTLING_CURRENT_VERSION;
    state.ControlMask = PROCESS_POWER_THROTTLING_EXECUTION_SPEED;  // ours to decide
    state.StateMask = 0;                                           // and never slowed down
    const bool unthrottled =
        SetProcessInformation(GetCurrentProcess(), ProcessPowerThrottling, &state, sizeof state) != FALSE;
    const bool raised = GetPriorityClass(GetCurrentProcess()) == NORMAL_PRIORITY_CLASS &&
                        SetPriorityClass(GetCurrentProcess(), ABOVE_NORMAL_PRIORITY_CLASS) != FALSE;
    if (raised) {
        std::thread([interfaceProcess] {
            // The start only: a game or a build must not give way to a music player for longer.
            std::this_thread::sleep_for(std::chrono::seconds(interfaceProcess ? 20 : 10));
            SetPriorityClass(GetCurrentProcess(), NORMAL_PRIORITY_CLASS);
        }).detach();
    }
    journal.Write(std::string("Speed: ") + (unthrottled ? "no power throttling" : "power throttling left to Windows") +
                  (raised ? ", raised priority while starting" : ""));
}

}  // namespace

void InstallSpeed(Journal& journal, const SpeedChoices& choices, bool interfaceProcess) {
    g_instant = choices.instantMotion;
    if (choices.fullPower) InstallPower(journal, interfaceProcess);
    if (interfaceProcess) InstallMotion(journal);  // the agent draws nothing
}

void SetInstantMotion(bool instant, Journal& journal) {
    if (g_instant.exchange(instant) == instant) return;
    journal.Write(std::string("Speed: animations ") +
                  (instant ? "skipped from now on" : "back; some only at Apple Music's next start"));
}

void LogSpeed(Journal& journal) {
    journal.Write("Speed: animations asked for " + std::to_string(g_systemAsked.load()) + " time(s) through Windows and " +
                  std::to_string(g_settingsAsked.load()) + " through UISettings, answered off");
}

}  // namespace ampify::win
