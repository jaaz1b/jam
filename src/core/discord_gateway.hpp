#pragma once

// Discord's gateway, for a presence shown by the account itself, without the Discord program: the messages of one
// connection and their timing, without any I/O. The Windows side (src/win/discord_account.*) moves the text of the
// messages. Reference: Discord's documentation, "Gateway" (opcodes, heartbeat, close codes) and "Social SDK" (the scope
// openid sdk.social_layer_presence, whose token may identify).

#include <cstdint>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

#include "discord_frame.hpp"

namespace ampify::discord {

// What a connection is worth, as Ampify.discord.status() says it.
enum class AccountState {
    Off,         // nothing to show, not connected
    Connecting,
    Online,
    Network,     // Discord cannot be reached, tried again by itself
    Token,       // Discord refuses the token: a new one is needed
    App,         // the application may not do this: Public Client or the Social SDK is not on for it
};

std::string_view NameOf(AccountState state);

// Why a connection ended, from the close code of the socket (0 when it just broke).
AccountState StateAfterClose(int closeCode);

// {"op":3,...}: the activity as an account shows it, under the application the token was given to. `largeImage` must
// already be one of Discord's own ("mp:external/..."), or an asset of the application. Without an activity, nothing is
// shown.
std::string PresenceJson(const std::string& name, const std::optional<Activity>& activity);

// One connection. Every time is in milliseconds, on any clock that only goes forward.
class GatewaySession {
public:
    static constexpr int64_t kMinGapMs = 4000;  // Discord takes 5 updates in 20 s

    GatewaySession(std::string token, int64_t now, int64_t minGapMs = kMinGapMs);

    // What to show from now on; sent once Discord is ready, the latest only.
    void Show(std::string presence) {
        m_presence = std::move(presence);
        m_dirty = true;
    }

    // A message from Discord. The messages to send are added to `out`.
    void Receive(std::string_view text, int64_t now, std::vector<std::string>& out);

    // What is due at `now`.
    void Tick(int64_t now, std::vector<std::string>& out);

    // When Tick has something to do, if no message comes before.
    int64_t NextTick() const;

    bool ready() const { return m_ready; }
    // True when the connection is over and another one has to be made: Discord asked for it, or went silent.
    bool over() const { return m_over; }
    // The account's name, once ready.
    const std::string& user() const { return m_user; }

private:
    std::string Heartbeat() const;

    std::string m_token;
    int64_t m_minGapMs;
    int64_t m_helloBy;  // Discord speaks first: silence until then ends the connection
    int64_t m_beatEveryMs = 0;
    int64_t m_nextBeat = 0;
    bool m_unanswered = false;  // a heartbeat that Discord has not answered
    std::optional<double> m_sequence;
    bool m_ready = false;
    bool m_over = false;
    bool m_dirty = false;
    std::string m_presence;
    std::optional<int64_t> m_lastShown;
    std::string m_user;
};

}  // namespace ampify::discord
