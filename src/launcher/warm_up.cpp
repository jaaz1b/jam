#include "warm_up.hpp"

#include <windows.h>

#include <algorithm>
#include <string>
#include <system_error>

#include "../core/apple_music.hpp"
#include "../core/text_util.hpp"
#include "../win/background.hpp"
#include "../win/package.hpp"
#include "../win/win_common.hpp"

namespace ampify::launcher {

namespace {

constexpr std::uintmax_t kMaxWarmBytes = 400ull * 1024 * 1024;
constexpr DWORD kChunkBytes = 1024 * 1024;

bool IsWorthReading(const std::filesystem::path& file) {
    const std::string extension = ToLowerAscii(win::ToUtf8(file.extension().wstring()));
    return extension == ".dll" || extension == ".exe" || extension == ".pri" || extension == ".winmd";
}

}  // namespace

std::vector<WarmFile> FilesToWarm(const std::filesystem::path& package, std::uintmax_t maxBytes) {
    namespace fs = std::filesystem;
    std::vector<WarmFile> files;
    std::error_code error;
    for (fs::recursive_directory_iterator it(package, fs::directory_options::skip_permission_denied, error), end;
         !error && it != end; it.increment(error)) {
        std::error_code ignored;
        if (!it->is_regular_file(ignored) || !IsWorthReading(it->path())) continue;
        const std::uintmax_t bytes = it->file_size(ignored);
        if (!ignored && bytes > 0) files.push_back({it->path(), bytes});
    }
    std::sort(files.begin(), files.end(), [](const WarmFile& a, const WarmFile& b) { return a.bytes > b.bytes; });
    std::uintmax_t total = 0;
    std::erase_if(files, [&](const WarmFile& file) {
        if (total + file.bytes > maxBytes) return true;
        total += file.bytes;
        return false;
    });
    return files;
}

void WarmAppleMusic(ampify::Journal& journal, const std::filesystem::path& package, void* stop) {
    const std::vector<WarmFile> files = FilesToWarm(package, kMaxWarmBytes);
    if (files.empty()) {
        journal.Write("Warm-up: Apple Music's files cannot be listed, nothing read ahead");
        return;
    }
    // Windows' own background mode: the reads wait for everyone else's.
    const bool background = SetThreadPriority(GetCurrentThread(), THREAD_MODE_BACKGROUND_BEGIN) != FALSE;
    std::vector<char> buffer(kChunkBytes);
    std::uintmax_t total = 0;
    size_t opened = 0;
    const ULONGLONG start = GetTickCount64();
    for (const WarmFile& file : files) {
        HANDLE handle = CreateFileW(file.path.c_str(), GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
                                    nullptr, OPEN_EXISTING, FILE_FLAG_SEQUENTIAL_SCAN, nullptr);
        if (handle == INVALID_HANDLE_VALUE) continue;
        opened++;
        DWORD read = 0;
        bool stopped = false;
        while (!stopped && ReadFile(handle, buffer.data(), kChunkBytes, &read, nullptr) && read > 0) {
            total += read;
            stopped = stop && WaitForSingleObject(stop, 0) == WAIT_OBJECT_0;
        }
        CloseHandle(handle);
        if (stopped) break;
    }
    if (background) SetThreadPriority(GetCurrentThread(), THREAD_MODE_BACKGROUND_END);
    journal.Write("Warm-up: " + std::to_string(opened) + " of " + std::to_string(files.size()) + " files read, " +
                  std::to_string(total / (1024 * 1024)) + " MB in " + std::to_string(GetTickCount64() - start) + " ms");
}

void PrelaunchAppleMusic(ampify::Journal& journal) {
    if (!win::ProcessIdsNamed(L"AppleMusic.exe").empty()) {
        journal.Write("Prelaunch: Apple Music already runs");
        return;
    }
    // Held until Apple Music's kernel has seen it, or a minute has passed: a later start by hand must show its window.
    HANDLE asked = CreateEventW(nullptr, TRUE, TRUE, win::kPrelaunchEvent);
    HANDLE hidden = CreateEventW(nullptr, TRUE, FALSE, win::kPrelaunchDoneEvent);
    DWORD processId = 0;
    const std::wstring app = win::FromUtf8(kAppUserModelId);
    const HRESULT started = ActivateApp(app.c_str(), &processId);
    if (SUCCEEDED(started)) {
        const bool done = hidden && WaitForSingleObject(hidden, 60 * 1000) == WAIT_OBJECT_0;
        journal.Write(done ? "Prelaunch: Apple Music waits in the notification area"
                           : "Prelaunch: Apple Music started, but its window was not hidden");
    } else {
        journal.Write("Prelaunch: Windows did not start Apple Music (code " + std::to_string(started) + ")");
    }
    if (hidden) CloseHandle(hidden);
    if (asked) CloseHandle(asked);
}

}  // namespace ampify::launcher
