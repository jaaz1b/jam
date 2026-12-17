#include "discord_gateway.hpp"

#include <algorithm>

#include "json.hpp"

namespace ampify::discord {

namespace {

constexpr int64_t kHelloWithinMs = 15000;

std::string Message(int op, Json data) {
    return Json(Json::Object{{"op", Json(static_cast<double>(op))}, {"d", std::move(data)}}).Dump();
}

std::string Text(const Json* value) {
    const std::string* text = value ? value->AsString() : nullptr;
    return text ? *text : std::string();
}

void SetIfAny(Json& object, const char* key, const std::string& value) {
    if (!value.empty()) object.Set(key, Json(value));
}

Json ActivityJson(const std::string& name, const Activity& activity) {
    Json out(Json::Object{});
    out.Set("name", Json(name));
    out.Set("type", Json(static_cast<double>(activity.type)));
    if (activity.statusDisplay >= 0) out.Set("status_display_type", Json(static_cast<double>(activity.statusDisplay)));
    SetIfAny(out, "details", activity.details);
    SetIfAny(out, "details_url", activity.detailsUrl);
    SetIfAny(out, "state", activity.state);
    SetIfAny(out, "state_url", activity.stateUrl);
    if (activity.startMs > 0 || activity.endMs > 0) {
        Json times(Json::Object{});  // the gateway counts in milliseconds
        if (activity.startMs > 0) times.Set("start", Json(static_cast<double>(activity.startMs)));
        if (activity.endMs > 0) times.Set("end", Json(static_cast<double>(activity.endMs)));
        out.Set("timestamps", std::move(times));
    }
    Json assets(Json::Object{});
    SetIfAny(assets, "large_image", activity.largeImage);
    SetIfAny(assets, "large_text", activity.largeText);
    SetIfAny(assets, "large_url", activity.largeUrl);
    SetIfAny(assets, "small_image", activity.smallImage);
    SetIfAny(assets, "small_text", activity.smallText);
    SetIfAny(assets, "small_url", activity.smallUrl);
    if (!assets.AsObject()->empty()) out.Set("assets", std::move(assets));
    if (!activity.buttons.empty()) {
        // Here the labels and the links go apart, unlike on the local pipe.
        Json::Array labels;
        Json::Array links;
        for (const Button& button : activity.buttons) {
            labels.push_back(Json(button.label));
            links.push_back(Json(button.url));
        }
        out.Set("buttons", Json(std::move(labels)));
        out.Set("metadata", Json(Json::Object{{"button_urls", Json(std::move(links))}}));
    }
    return out;
}

}  // namespace

std::string_view NameOf(AccountState state) {
    switch (state) {
        case AccountState::Off: return "off";
        case AccountState::Connecting: return "connecting";
        case AccountState::Online: return "online";
        case AccountState::Network: return "network";
        case AccountState::Token: return "token";
        case AccountState::App: return "app";
    }
    return "off";
}

AccountState StateAfterClose(int closeCode) {
    if (closeCode == 4004) return AccountState::Token;                      // authentication failed
    if (closeCode == 4013 || closeCode == 4014) return AccountState::App;   // intents invalid, or not allowed
    return AccountState::Network;
}

std::string PresenceJson(const std::string& name, const std::optional<Activity>& activity) {
    Json::Array activities;
    if (activity) activities.push_back(ActivityJson(name, *activity));
    return Message(3, Json(Json::Object{{"since", Json(0.0)},
                                        {"activities", Json(std::move(activities))},
                                        {"status", Json("online")},
                                        {"afk", Json(false)}}));
}

GatewaySession::GatewaySession(std::string token, int64_t now, int64_t minGapMs)
    : m_token(std::move(token)), m_minGapMs(minGapMs), m_helloBy(now + kHelloWithinMs) {}

std::string GatewaySession::Heartbeat() const { return Message(1, m_sequence ? Json(*m_sequence) : Json()); }

void GatewaySession::Receive(std::string_view text, int64_t now, std::vector<std::string>& out) {
    std::optional<Json> message = Json::Parse(text);
    const Json* op = message ? message->Find("op") : nullptr;
    if (!op || !op->AsNumber() || m_over) return;
    if (const Json* sequence = message->Find("s"); sequence && sequence->AsNumber()) m_sequence = *sequence->AsNumber();
    const Json* data = message->Find("d");

    switch (static_cast<int>(*op->AsNumber())) {
        case 10: {  // hello
            const Json* every = data ? data->Find("heartbeat_interval") : nullptr;
            double interval = every && every->AsNumber() ? *every->AsNumber() : 41250;
            m_beatEveryMs = static_cast<int64_t>(std::clamp(interval, 1000.0, 600000.0));
            m_nextBeat = now + m_beatEveryMs / 2;  // the first one early, as Discord asks
            Json about(Json::Object{{"os", Json("windows")}, {"browser", Json("Jam")}, {"device", Json("Jam")}});
            out.push_back(Message(2, Json(Json::Object{{"token", Json("Bearer " + m_token)},
                                                       {"intents", Json(0.0)},
                                                       {"properties", std::move(about)},
                                                       {"compress", Json(false)}})));
            break;
        }
        case 1:  // asked for a heartbeat now
            out.push_back(Heartbeat());
            break;
        case 11:
            m_unanswered = false;
            break;
        case 7:  // reconnect
        case 9:  // invalid session
            m_over = true;
            break;
        case 0:
            if (Text(message->Find("t")) == "READY") {
                const Json* user = data ? data->Find("user") : nullptr;
                if (user) m_user = Text(user->Find("global_name"));
                if (user && m_user.empty()) m_user = Text(user->Find("username"));
                m_ready = true;
            }
            break;
        default:
            break;
    }
    Tick(now, out);
}

void GatewaySession::Tick(int64_t now, std::vector<std::string>& out) {
    if (m_over) return;
    if (m_beatEveryMs == 0) {
        if (now >= m_helloBy) m_over = true;
        return;
    }
    if (now >= m_nextBeat) {
        if (m_unanswered) {  // a whole interval without an answer: the line is dead
            m_over = true;
            return;
        }
        out.push_back(Heartbeat());
        m_unanswered = true;
        m_nextBeat = now + m_beatEveryMs;
    }
    if (m_ready && m_dirty && (!m_lastShown || now >= *m_lastShown + m_minGapMs)) {
        out.push_back(m_presence);
        m_dirty = false;
        m_lastShown = now;
    }
}

int64_t GatewaySession::NextTick() const {
    if (m_beatEveryMs == 0) return m_helloBy;
    if (m_ready && m_dirty && m_lastShown) return std::min(m_nextBeat, *m_lastShown + m_minGapMs);
    return m_nextBeat;
}

}  // namespace ampify::discord
