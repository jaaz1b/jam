// Natives of the module discord (src/core/prelude/discord.cpp). Permission: ipc.discord. Setting: discord.enabled.

#include "discord.hpp"

#include "../api/bridge.hpp"
#include "../api/module.hpp"
#include "../json.hpp"
#include "service_gate.hpp"

namespace ampify::natives {

namespace {

struct DiscordNatives : ScriptBridge {
    // native.discordSet(activityJson): true when the host took the activity.
    AMPIFY_NATIVE(Set) {
        ScriptExtension* ext = Owner(ctx);
        JSValue failure = JS_UNDEFINED;
        if (!Require(ctx, ext, "ipc.discord", &failure)) return failure;
        std::optional<Json> value = Json::Parse(String(ctx, argc, argv, 0).value_or(""));
        if (!value || !value->AsObject()) return Throw(ctx, "TypeError", "discord.setActivity expects an object");
        const Json* clientId = value->Find("clientId");
        if (!clientId || !clientId->AsString() || !discord::IsValidClientId(*clientId->AsString())) {
            return Throw(ctx, "TypeError",
                         "discord.setActivity expects clientId, the Discord application id (17 to 20 digits)");
        }
        std::string error;
        std::optional<discord::Activity> activity = discord::ActivityFromJson(*value, &error);
        if (!activity) return Throw(ctx, "TypeError", error);

        if (!ServiceGate::Open(ext, kDiscordKey, "Discord")) return JS_FALSE;
        DiscordHost* discordHost = HostOf(ext).Capability<DiscordHost>();
        if (!discordHost) return JS_FALSE;
        if (const Json* token = value->Find("token"); token && token->AsString() && !token->AsString()->empty()) {
            // It becomes part of a message: letters, digits and a few signs, as Discord gives them.
            if (token->AsString()->size() > 4096 ||
                token->AsString()->find_first_not_of("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
                                                     "._~+/=-") != std::string::npos) {
                return Throw(ctx, "TypeError", "discord.setActivity: the token is not one of Discord's");
            }
            const Json* name = value->Find("name");
            std::string shownAs = name && name->AsString() ? name->AsString()->substr(0, 64) : std::string();
            return JS_NewBool(ctx, discordHost->ShowOnAccount(ext->id(), {*clientId->AsString(), *token->AsString(),
                                                                          shownAs.empty() ? "Apple Music" : shownAs,
                                                                          *activity}));
        }
        return JS_NewBool(ctx, discordHost->SetActivity(ext->id(), *clientId->AsString(), *activity));
    }

    AMPIFY_NATIVE(Clear) {
        ScriptExtension* ext = Owner(ctx);
        JSValue failure = JS_UNDEFINED;
        if (!Require(ctx, ext, "ipc.discord", &failure)) return failure;
        if (DiscordHost* discordHost = HostOf(ext).Capability<DiscordHost>()) discordHost->ClearActivity(ext->id());
        return JS_UNDEFINED;
    }

    // native.discordStatus(): {"state":"online","user":"..."}.
    AMPIFY_NATIVE(Status) {
        ScriptExtension* ext = Owner(ctx);
        JSValue failure = JS_UNDEFINED;
        if (!Require(ctx, ext, "ipc.discord", &failure)) return failure;
        DiscordHost::Status status;
        if (DiscordHost* host = HostOf(ext).Capability<DiscordHost>()) status = host->AccountStatus();
        std::string json = Json(Json::Object{{"state", Json(std::string(discord::NameOf(status.state)))},
                                             {"user", Json(status.user)}}).Dump();
        return JS_NewStringLen(ctx, json.data(), json.size());
    }

    // native.discordProtect(text, undo): the text made unreadable for other accounts of the PC, or read again; null
    // when it cannot be done.
    AMPIFY_NATIVE(Protect) {
        ScriptExtension* ext = Owner(ctx);
        JSValue failure = JS_UNDEFINED;
        if (!Require(ctx, ext, "ipc.discord", &failure)) return failure;
        DiscordHost* host = HostOf(ext).Capability<DiscordHost>();
        std::string text = String(ctx, argc, argv, 0).value_or("");
        bool undo = argc > 1 && JS_ToBool(ctx, argv[1]) > 0;
        std::optional<std::string> done;
        if (host) done = undo ? host->Unprotect(text) : host->Protect(text);
        return done ? JS_NewStringLen(ctx, done->data(), done->size()) : JS_NULL;
    }
};

}  // namespace

void DefineDiscord(api::NativeScope& scope) {
    scope.Function("discordSet", DiscordNatives::Set, 1);
    scope.Function("discordClear", DiscordNatives::Clear, 0);
    scope.Function("discordStatus", DiscordNatives::Status, 0);
    scope.Function("discordProtect", DiscordNatives::Protect, 2);
}

// The presence of an element goes away with it.
void StopDiscord(ScriptExtension& extension) {
    if (!extension.manifest().HasPermission("ipc.discord")) return;
    if (DiscordHost* host = ScriptBridge::HostOf(&extension).Capability<DiscordHost>()) host->ClearActivity(extension.id());
}

}  // namespace ampify::natives
