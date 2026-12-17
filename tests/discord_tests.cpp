// Discord Rich Presence: the IPC framing, the handshake and SET_ACTIVITY payloads (src/core/discord_frame.*), and
// Ampify.discord against a host that records what it is asked to show.

#include <string>

#include "../src/core/discord_frame.hpp"
#include "../src/core/discord_gateway.hpp"
#include "service_host.hpp"
#include "test.hpp"

namespace {

using ampify::discord::Opcode;

const std::string kClient = "123456789012345678";

}  // namespace

TEST_CASE(DiscordFrame_EncodesOpcodeAndLengthLittleEndian) {
    std::string frame = ampify::discord::EncodeFrame(Opcode::Frame, "{}");
    CHECK(frame == std::string("\x01\x00\x00\x00\x02\x00\x00\x00{}", 10));
    std::string big = ampify::discord::EncodeFrame(Opcode::Handshake, std::string(300, 'a'));
    CHECK(big.size() == 308);
    CHECK(static_cast<unsigned char>(big[4]) == 0x2C && static_cast<unsigned char>(big[5]) == 0x01);
}

TEST_CASE(DiscordFrame_ReaderCutsFramesFromAnyChunks) {
    std::string bytes = ampify::discord::EncodeFrame(Opcode::Frame, R"({"a":1})") +
                        ampify::discord::EncodeFrame(Opcode::Ping, "{}");
    ampify::discord::FrameReader reader;
    for (char c : bytes.substr(0, 9)) reader.Feed(std::string(1, c));
    CHECK(!reader.Next());  // header and one byte only
    reader.Feed(bytes.substr(9));
    auto first = reader.Next();
    CHECK(first && first->opcode == Opcode::Frame && first->json == R"({"a":1})");
    auto second = reader.Next();
    CHECK(second && second->opcode == Opcode::Ping && second->json == "{}");
    CHECK(!reader.Next());
    CHECK(!reader.failed());
}

TEST_CASE(DiscordFrame_ReaderRefusesBrokenStreams) {
    ampify::discord::FrameReader tooLong;
    tooLong.Feed(std::string("\x01\x00\x00\x00\xFF\xFF\xFF\x00", 8));
    CHECK(!tooLong.Next());
    CHECK(tooLong.failed());

    ampify::discord::FrameReader unknown;
    unknown.Feed(std::string("\x09\x00\x00\x00\x00\x00\x00\x00", 8));
    CHECK(!unknown.Next());
    CHECK(unknown.failed());
}

TEST_CASE(DiscordFrame_HandshakeAndActivityPayloads) {
    CHECK(ampify::discord::HandshakeJson(kClient) == R"({"v":1,"client_id":"123456789012345678"})");

    ampify::discord::Activity activity;
    activity.details = "Title";
    activity.state = "by Artist";
    activity.largeImage = "logo";
    activity.startMs = 1700000000500;
    std::string json = ampify::discord::SetActivityJson(42, activity, "7");
    CHECK(json == R"({"cmd":"SET_ACTIVITY","args":{"pid":42,"activity":{"details":"Title","state":"by Artist",)"
                  R"("timestamps":{"start":1700000000},"assets":{"large_image":"logo"},"instance":false}},"nonce":"7"})");

    std::string cleared = ampify::discord::SetActivityJson(42, std::nullopt, "8");
    CHECK(cleared == R"({"cmd":"SET_ACTIVITY","args":{"pid":42,"activity":null},"nonce":"8"})");
}

TEST_CASE(DiscordFrame_ActivityFromJsonChecksFields) {
    std::string error;
    auto parse = [&](const std::string& text) {
        error.clear();
        return ampify::discord::ActivityFromJson(*ampify::Json::Parse(text), &error);
    };
    auto ok = parse(R"({"clientId":"1","details":"Title","state":"A","endMs":2000})");
    CHECK(ok && ok->details == "Title" && ok->state == "A " && ok->endMs == 2000);  // one byte is padded

    CHECK(!parse(R"({"detail":"faute de frappe"})") && error.find("detail") != std::string::npos);
    CHECK(!parse(R"({"details":3})"));
    CHECK(!parse(R"({"largeImage":"x"})"));  // neither details nor state
    CHECK(!parse(R"({"details":"x","startMs":-5})"));
    CHECK(!parse(R"([1])"));

    // Longer than 128 bytes: cut on a character boundary.
    std::string accents;
    for (int i = 0; i < 100; i++) accents += "é";  // 200 bytes
    auto cut = parse(R"({"details":")" + accents + R"("})");
    CHECK(cut && cut->details.size() == 128);
}

TEST_CASE(DiscordFrame_ListeningActivityWithLinksAndButtons) {
    std::string error;
    auto activity = ampify::discord::ActivityFromJson(
        *ampify::Json::Parse(R"({"type":"listening","statusDisplay":"state","details":"Title","state":"Artist",)"
                             R"("detailsUrl":"https://music.apple.com/song/1","largeUrl":"https://example.com/a",)"
                             R"("buttons":[{"label":"Listen on Apple Music","url":"https://music.apple.com/song/1"},)"
                             R"({"label":"song.link","url":"https://song.link/i/1"}]})"),
        &error);
    CHECK(activity);
    CHECK(error.empty());
    if (!activity) return;
    CHECK(activity->type == 2);
    CHECK(activity->statusDisplay == 1);
    CHECK(activity->buttons.size() == 2);

    std::string json = ampify::discord::SetActivityJson(1, activity, "n");
    CHECK(json.find(R"("type":2)") != std::string::npos);
    CHECK(json.find(R"("status_display_type":1)") != std::string::npos);
    CHECK(json.find(R"("details_url":"https://music.apple.com/song/1")") != std::string::npos);
    CHECK(json.find(R"("large_url":"https://example.com/a")") != std::string::npos);
    CHECK(json.find(R"("buttons":[{"label":"Listen on Apple Music","url":"https://music.apple.com/song/1"},)"
                    R"({"label":"song.link","url":"https://song.link/i/1"}])") != std::string::npos);
}

TEST_CASE(DiscordFrame_RefusesBadLinksButtonsAndKinds) {
    std::string error;
    auto parse = [&](const std::string& text) {
        error.clear();
        return ampify::discord::ActivityFromJson(*ampify::Json::Parse(text), &error);
    };
    CHECK(!parse(R"({"details":"x y","type":"dancing"})") && error.find("type") != std::string::npos);
    CHECK(!parse(R"({"details":"x y","statusDisplay":"album"})"));
    CHECK(!parse(R"({"details":"x y","stateUrl":"http://plain.example"})") && error.find("https") != std::string::npos);
    CHECK(!parse(R"({"details":"x y","buttons":[{"label":"a","url":"https://a.b"},{"label":"b","url":"https://a.b"},)"
                 R"({"label":"c","url":"https://a.b"}]})"));  // three buttons
    CHECK(!parse(R"({"details":"x y","buttons":[{"label":"","url":"https://a.b"}]})"));
    CHECK(!parse(R"({"details":"x y","buttons":[{"label":"a","url":"javascript:1"}]})"));
    CHECK(!parse(R"({"details":"x y","buttons":[{"label":"a","url":"https://a.b","extra":1}]})"));

    // A label longer than Discord's 32 bytes is cut, like the other texts.
    auto cut = parse(R"({"details":"x y","buttons":[{"label":"0123456789012345678901234567890123456789",)"
                     R"("url":"https://a.b"}]})");
    CHECK(cut && cut->buttons.size() == 1 && cut->buttons[0].label.size() == 32);
    // Without a type, the payload keeps Discord's default (playing) and says nothing.
    auto plain = parse(R"({"details":"x y"})");
    CHECK(plain && ampify::discord::SetActivityJson(1, plain, "n").find("\"type\"") == std::string::npos);
}

TEST_CASE(DiscordFrame_ReadyErrorAndClientIds) {
    ampify::discord::Frame ready{Opcode::Frame, R"({"cmd":"DISPATCH","evt":"READY","data":{"v":1}})"};
    CHECK(ampify::discord::IsReady(ready));
    CHECK(!ampify::discord::ErrorOf(ready));
    ampify::discord::Frame error{Opcode::Frame, R"({"cmd":"SET_ACTIVITY","evt":"ERROR","data":{"message":"no"}})"};
    CHECK(!ampify::discord::IsReady(error));
    CHECK(ampify::discord::ErrorOf(error).value_or("") == "no");
    ampify::discord::Frame closed{Opcode::Close, R"({"code":4000,"message":"invalid client id"})"};
    CHECK(ampify::discord::ErrorOf(closed).value_or("") == "invalid client id");

    CHECK(ampify::discord::IsValidClientId(kClient));
    CHECK(!ampify::discord::IsValidClientId("1234"));
    CHECK(!ampify::discord::IsValidClientId("12345678901234567x"));
}

TEST_CASE(DiscordModule_NeedsPermissionSettingAndValidActivity) {
    ampify::test::ServiceFixture<> f;
    const std::string script = R"(
        try { Ampify.discord.setActivity({ clientId: "123456789012345678", details: "x" }); }
        catch (e) { Ampify.log("refused " + e.name); }
    )";
    auto without = f.Make("discord-none", script);
    CHECK(without->Start());
    CHECK(f.Logged("refused PermissionDenied"));

    auto off = f.Make("discord-off", R"(
        Ampify.log("shown " + Ampify.discord.setActivity({ clientId: "123456789012345678", details: "Title" }));
    )", R"("ipc.discord")");
    CHECK(off->Start());
    CHECK(f.Logged("shown false"));
    CHECK(f.Logged("Discord: off (setting discord.enabled is 0)"));
    CHECK(f.host.activities.empty());

    f.host.settings["discord.enabled"] = "1";
    auto on = f.Make("discord-on", R"(
        Ampify.log("shown " + Ampify.discord.setActivity({ clientId: "123456789012345678", details: "Title",
                                                       state: "Artist", startMs: 1000 }));
        try { Ampify.discord.setActivity({ clientId: "abc", details: "x" }); } catch (e) { Ampify.log("id " + e.name); }
        try { Ampify.discord.setActivity({ clientId: "123456789012345678", detail: "x" }); }
        catch (e) { Ampify.log("field " + e.name); }
    )", R"("ipc.discord")");
    CHECK(on->Start());
    CHECK(f.Logged("shown true"));
    CHECK(f.Logged("id TypeError"));
    CHECK(f.Logged("field TypeError"));
    CHECK(f.host.activities.size() == 1);
    CHECK(f.host.activities[0].elementId == "discord-on" && f.host.activities[0].clientId == kClient);
    CHECK(f.host.activities[0].activity.state == "Artist" && f.host.activities[0].activity.startMs == 1000);

    on->Stop();  // the presence goes away with the element
    CHECK(f.host.clearedActivities.size() == 1 && f.host.clearedActivities[0] == "discord-on");
}

// --- The account's own connection (src/core/discord_gateway.*) ---------------------------------------------------------

namespace {

using ampify::discord::AccountState;
using ampify::discord::GatewaySession;

constexpr char kHello[] = R"({"op":10,"d":{"heartbeat_interval":40000}})";
constexpr char kReadyMessage[] =
    R"({"op":0,"s":1,"t":"READY","d":{"user":{"username":"zoe","global_name":"Zoé"}}})";

bool Holds(const std::string& text, const std::string& part) { return text.find(part) != std::string::npos; }

}  // namespace

TEST_CASE(DiscordGateway_IdentifiesWithTheTokenThenShowsTheLatest) {
    GatewaySession session("tok", 0);
    std::vector<std::string> out;
    session.Show("first");
    session.Show("latest");
    session.Tick(10, out);
    CHECK(out.empty());  // Discord speaks first
    session.Receive(kHello, 100, out);
    CHECK(out.size() == 1 && Holds(out[0], R"("op":2)") && Holds(out[0], R"("token":"Bearer tok")"));
    CHECK(!session.ready());
    session.Receive(kReadyMessage, 200, out);
    CHECK(session.ready() && session.user() == "Zoé");
    CHECK(out.size() == 2 && out[1] == "latest");

    // The next change waits for the gap, and only the last one goes.
    session.Show("a");
    session.Show("b");
    session.Tick(300, out);
    CHECK(out.size() == 2 && session.NextTick() == 4200);
    session.Tick(4200, out);
    CHECK(out.size() == 3 && out[2] == "b");
}

TEST_CASE(DiscordGateway_HeartbeatsCarryTheSequenceAndASilentLineEnds) {
    GatewaySession session("tok", 0);
    std::vector<std::string> out;
    session.Receive(kHello, 0, out);
    session.Receive(kReadyMessage, 10, out);
    out.clear();
    CHECK(session.NextTick() == 20000);
    session.Tick(20000, out);
    CHECK(out.size() == 1 && out[0] == R"({"op":1,"d":1})");
    session.Receive(R"({"op":11})", 20100, out);
    session.Tick(60000, out);
    CHECK(out.size() == 2 && !session.over());
    session.Tick(100000, out);  // the second one was never answered
    CHECK(session.over());
}

TEST_CASE(DiscordGateway_EndsWhenDiscordNeverSpeaksOrAsksForIt) {
    std::vector<std::string> out;
    GatewaySession silent("tok", 1000);
    silent.Tick(15999, out);
    CHECK(!silent.over());
    silent.Tick(16000, out);
    CHECK(silent.over());
    for (const char* text : {R"({"op":7})", R"({"op":9,"d":false})"}) {
        GatewaySession session("tok", 0);
        session.Receive(text, 1, out);
        CHECK(session.over());
    }
    GatewaySession nonsense("tok", 0);
    nonsense.Receive("not json", 1, out);
    nonsense.Receive(R"({"op":"10"})", 1, out);
    CHECK(!nonsense.over() && out.empty());
}

TEST_CASE(DiscordGateway_PresenceAndCloseCodes) {
    ampify::discord::Activity activity;
    activity.type = 2;
    activity.statusDisplay = 1;
    activity.details = "Halo";
    activity.state = "Beyoncé";
    activity.largeImage = "mp:external/x";
    activity.startMs = 1700000000500;
    activity.buttons = {{"Listen", "https://music.apple.com/1"}};
    std::string json = ampify::discord::PresenceJson("Apple Music", activity);
    CHECK(json == R"({"op":3,"d":{"since":0,"activities":[{"name":"Apple Music","type":2,"status_display_type":1,)"
                  R"("details":"Halo","state":"Beyoncé","timestamps":{"start":1700000000500},)"
                  R"("assets":{"large_image":"mp:external/x"},"buttons":["Listen"],)"
                  R"("metadata":{"button_urls":["https://music.apple.com/1"]}}],"status":"online","afk":false}})");
    CHECK(Holds(ampify::discord::PresenceJson("", std::nullopt), R"("activities":[])"));

    CHECK(ampify::discord::StateAfterClose(4004) == AccountState::Token);
    CHECK(ampify::discord::StateAfterClose(4014) == AccountState::App);
    CHECK(ampify::discord::StateAfterClose(0) == AccountState::Network);
}

TEST_CASE(DiscordModule_ShowsOnTheAccountOfAToken) {
    ampify::test::ServiceFixture<> f;
    f.host.settings["discord.enabled"] = "1";
    auto element = f.Make("discord-account", R"(
        const activity = { clientId: "123456789012345678", token: "tok.en-1", name: "Apple Music", details: "Title" };
        Ampify.log("shown " + Ampify.discord.setActivity(activity));
        try { Ampify.discord.setActivity({ ...activity, token: "a\r\nb" }); } catch (e) { Ampify.log("token " + e.name); }
        const { state, user } = Ampify.discord.status();
        Ampify.log("status " + state + " " + user);
        const kept = Ampify.discord.protect("sécret");
        Ampify.log("kept " + kept + " " + Ampify.discord.unprotect(kept) + " " + Ampify.discord.unprotect("x"));
    )", R"("ipc.discord")");
    CHECK(element->Start());
    CHECK(f.Logged("shown true"));
    CHECK(f.Logged("token TypeError"));
    CHECK(f.Logged("status online zoe"));
    CHECK(f.Logged("kept sealed:sécret sécret null"));
    CHECK(f.host.activities.empty());  // the Discord program is not asked
    CHECK(f.host.onAccount.size() == 1);
    if (f.host.onAccount.size() == 1) {
        CHECK(f.host.onAccount[0].token == "tok.en-1" && f.host.onAccount[0].name == "Apple Music");
        CHECK(f.host.onAccount[0].activity.details == "Title");
    }
}
