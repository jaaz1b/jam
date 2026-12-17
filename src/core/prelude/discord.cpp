// Module discord: Ampify.discord, the status shown on the user's Discord profile. Natives: src/core/natives/discord.cpp.

namespace ampify::prelude {

extern const char kDiscord[];
const char kDiscord[] = R"AMPIFYJS(
  Ampify.discord = {
    // activity: { clientId, type, statusDisplay, details, state, largeImage, largeText, smallImage, smallText,
    // detailsUrl, stateUrl, largeUrl, smallUrl, buttons: [{ label, url }], startMs, endMs }.
    // With token (an access token of the scope sdk.social_layer_presence), it is shown on that account, without the
    // Discord program, called name; without one, through the Discord program open on this PC.
    // Returns false when Discord Rich Presence is off (setting discord.enabled) or not offered by this host.
    setActivity(activity) {
      if (typeof activity !== "object" || activity === null) throw new TypeError("discord.setActivity expects an object");
      return native.discordSet(JSON.stringify(activity));
    },
    clear() {
      native.discordClear();
    },
    // How the account's connection goes: { state, user }, state being "off", "connecting", "online", "network" (tried
    // again by itself), "token" (refused: a new one is needed) or "app" (the application may not show a status).
    status: () => JSON.parse(native.discordStatus()),
    // A text for this Windows account only, and back; null when it cannot be done.
    protect: (text) => native.discordProtect(String(text), false),
    unprotect: (text) => native.discordProtect(String(text), true),
  };
)AMPIFYJS";

}  // namespace ampify::prelude
