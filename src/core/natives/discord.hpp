#pragma once

// The optional host service behind Ampify.discord (permission ipc.discord, setting discord.enabled). The Windows host
// talks to Discord itself with the account's token (src/win/discord_account.*), or, without one, to the Discord program
// through \\.\pipe\discord-ipc-<n> (src/win/discord_ipc.*).

#include <optional>
#include <string>
#include <string_view>

#include "../discord_gateway.hpp"

namespace ampify {

struct DiscordHost {
    static constexpr std::string_view kCapabilityName = "discord";
    virtual ~DiscordHost() = default;

    // Shows the activity of an element, under the Discord application `clientId` (17 to 20 digits). The call
    // returns at once: the connection, and a new try when Discord is closed, happen on the host's own thread. The
    // last element to call wins. False when the host cannot take it.
    virtual bool SetActivity(const std::string& elementId, const std::string& clientId,
                             const discord::Activity& activity) = 0;

    // Shows the activity on the account `token` was given for, without the Discord program. `name` is what the
    // member list calls it. Returns at once, as above; AccountStatus says how it goes.
    struct AccountActivity {
        std::string clientId;
        std::string token;
        std::string name;
        discord::Activity activity;
    };
    virtual bool ShowOnAccount(const std::string&, const AccountActivity&) { return false; }

    struct Status {
        discord::AccountState state = discord::AccountState::Off;
        std::string user;  // the account's name, once connected
    };
    virtual Status AccountStatus() { return {}; }

    // A text only this Windows account can read again, for the tokens an element keeps. nullopt when Windows refuses.
    virtual std::optional<std::string> Protect(const std::string&) { return std::nullopt; }
    virtual std::optional<std::string> Unprotect(const std::string&) { return std::nullopt; }

    // Clears the presence if this element set it. Called by Ampify.discord.clear and when the element stops.
    virtual void ClearActivity(const std::string& elementId) = 0;
};

}  // namespace ampify
