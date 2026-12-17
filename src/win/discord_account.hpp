#pragma once

// The user's Discord status without the Discord program: a connection to Discord's gateway made with the account's own
// token, over WinHTTP's WebSocket. One worker thread owns the connection; Show() only stores what to show and wakes it.
// Connected only while there is something to show, and two minutes more, so that a pause does not sign the account off
// and on. What is said on the line is in src/core/discord_gateway.*.

#include <windows.h>
#include <winhttp.h>

#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <deque>
#include <mutex>
#include <optional>
#include <string>
#include <thread>

#include "../core/discord_gateway.hpp"
#include "../core/journal.hpp"

namespace ampify::win {

class DiscordAccount {
public:
    // Where the gateway is and how long things wait; the tests bring their own.
    struct Options {
        std::wstring host = L"gateway.discord.gg";
        uint16_t port = 443;
        bool secure = true;
        int64_t minGapMs = discord::GatewaySession::kMinGapMs;
        int64_t idleMs = 120000;
        int64_t firstRetryMs = 5000;
    };

    explicit DiscordAccount(Journal& journal) : DiscordAccount(journal, Options()) {}
    DiscordAccount(Journal& journal, Options options);
    ~DiscordAccount();

    DiscordAccount(const DiscordAccount&) = delete;
    DiscordAccount& operator=(const DiscordAccount&) = delete;

    // Shows `presence` (discord::PresenceJson) on the account `token` belongs to. Returns at once. A token Discord
    // refused is not tried again: the state stays Token until another one comes.
    void Show(const std::string& token, std::string presence);

    // Shows nothing any more.
    void Clear();

    discord::AccountState state() const;
    std::string user() const;

private:
    // What the reading thread hands over.
    struct Inbox {
        std::deque<std::string> messages;
        bool closed = false;
        int closeCode = 0;
    };

    // What a socket is made from, closed after it.
    struct Parents {
        HINTERNET session = nullptr;
        HINTERNET connection = nullptr;
        ~Parents() {
            if (connection) WinHttpCloseHandle(connection);
            if (session) WinHttpCloseHandle(session);
        }
    };

    void Run();
    // One connection, from the call to its end. The state it leaves the account in.
    discord::AccountState Converse(const std::string& token);
    // The open socket, or nullptr.
    HINTERNET Open(Parents& parents);
    void Read(HINTERNET socket);
    bool Send(HINTERNET socket, const std::string& text);
    void SetState(discord::AccountState state);
    // Takes over `handle` as the one a stop has to close; false when the stop already came.
    bool Hold(HINTERNET handle);
    void CloseHeld();

    Journal& m_journal;
    Options m_options;

    mutable std::mutex m_mutex;
    std::condition_variable m_wake;
    std::string m_token;
    std::string m_presence;
    bool m_shown = false;   // something to show
    bool m_dirty = false;
    bool m_stop = false;
    HINTERNET m_held = nullptr;  // the request or the socket in use: closing it ends a wait on it
    Inbox m_inbox;
    discord::AccountState m_state = discord::AccountState::Off;
    std::string m_user;

    std::thread m_thread;
};

// DPAPI, for the Windows account running this process, as Base64. nullopt when Windows refuses.
std::optional<std::string> ProtectForUser(const std::string& text);
std::optional<std::string> UnprotectForUser(const std::string& text);

}  // namespace ampify::win
