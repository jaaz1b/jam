#include "discord_account.hpp"

#include <wincrypt.h>

#include <algorithm>
#include <vector>

#include "../core/base64.hpp"
#include "../core/i18n.hpp"

namespace ampify::win {

namespace {

using discord::AccountState;

constexpr int64_t kLongestRetryMs = 120000;
constexpr size_t kMaxMessageBytes = size_t{4} << 20;  // READY is a few kilobytes

int64_t Now() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

}  // namespace

DiscordAccount::DiscordAccount(Journal& journal, Options options) : m_journal(journal), m_options(std::move(options)) {
    m_thread = std::thread([this] { Run(); });
}

DiscordAccount::~DiscordAccount() {
    {
        std::lock_guard<std::mutex> guard(m_mutex);
        m_stop = true;
    }
    m_wake.notify_all();
    CloseHeld();
    if (m_thread.joinable()) m_thread.join();
}

void DiscordAccount::Show(const std::string& token, std::string presence) {
    {
        std::lock_guard<std::mutex> guard(m_mutex);
        m_token = token;
        m_presence = std::move(presence);
        m_shown = true;
        m_dirty = true;
    }
    m_wake.notify_all();
}

void DiscordAccount::Clear() {
    {
        std::lock_guard<std::mutex> guard(m_mutex);
        if (!m_shown) return;
        m_presence = discord::PresenceJson({}, std::nullopt);
        m_shown = false;
        m_dirty = true;
    }
    m_wake.notify_all();
}

AccountState DiscordAccount::state() const {
    std::lock_guard<std::mutex> guard(m_mutex);
    return m_state;
}

std::string DiscordAccount::user() const {
    std::lock_guard<std::mutex> guard(m_mutex);
    return m_user;
}

void DiscordAccount::SetState(AccountState state) {
    std::lock_guard<std::mutex> guard(m_mutex);
    m_state = state;
}

bool DiscordAccount::Hold(HINTERNET handle) {
    std::lock_guard<std::mutex> guard(m_mutex);
    if (m_stop) return false;
    m_held = handle;
    return true;
}

void DiscordAccount::CloseHeld() {
    HINTERNET handle = nullptr;
    {
        std::lock_guard<std::mutex> guard(m_mutex);
        std::swap(handle, m_held);
    }
    if (handle) WinHttpCloseHandle(handle);
}

void DiscordAccount::Run() {
    std::string refused;  // the token Discord would not take
    int64_t retryMs = m_options.firstRetryMs;
    while (true) {
        std::string token;
        {
            std::unique_lock<std::mutex> lock(m_mutex);
            m_wake.wait(lock, [&] { return m_stop || (m_shown && m_token != refused); });
            if (m_stop) return;
            token = m_token;
            m_state = AccountState::Connecting;
        }
        int64_t started = Now();
        AccountState end = Converse(token);
        SetState(end);
        if (end == AccountState::Token || end == AccountState::App) {
            refused = token;
            m_journal.Write(i18n::Text(end == AccountState::Token ? "discord.tokenRefused" : "discord.appRefused"));
            continue;
        }
        if (end == AccountState::Off) continue;
        // A connection that held for a minute starts the waits over.
        if (Now() - started > 60000) retryMs = m_options.firstRetryMs;
        std::unique_lock<std::mutex> lock(m_mutex);
        m_wake.wait_for(lock, std::chrono::milliseconds(retryMs), [this] { return m_stop; });
        if (m_stop) return;
        retryMs = std::min(retryMs * 2, kLongestRetryMs);
    }
}

HINTERNET DiscordAccount::Open(Parents& parents) {
    parents.session = WinHttpOpen(L"Jam/2.0", WINHTTP_ACCESS_TYPE_AUTOMATIC_PROXY, WINHTTP_NO_PROXY_NAME,
                                  WINHTTP_NO_PROXY_BYPASS, 0);
    if (!parents.session) return nullptr;
    // Discord may stay silent for 40 s between two heartbeats: reading has no limit of its own, the session has.
    WinHttpSetTimeouts(parents.session, 5000, 5000, 5000, 0);
    parents.connection = WinHttpConnect(parents.session, m_options.host.c_str(), m_options.port, 0);
    if (!parents.connection) return nullptr;
    HINTERNET request = WinHttpOpenRequest(parents.connection, L"GET", L"/?v=10&encoding=json", nullptr,
                                           WINHTTP_NO_REFERER, WINHTTP_DEFAULT_ACCEPT_TYPES,
                                           m_options.secure ? WINHTTP_FLAG_SECURE : 0);
    if (!request) return nullptr;
    if (!Hold(request)) {
        WinHttpCloseHandle(request);
        return nullptr;
    }
    DWORD answerWithin = 10000;
    WinHttpSetOption(request, WINHTTP_OPTION_RECEIVE_RESPONSE_TIMEOUT, &answerWithin, sizeof answerWithin);
    HINTERNET socket = nullptr;
    if (WinHttpSetOption(request, WINHTTP_OPTION_UPGRADE_TO_WEB_SOCKET, nullptr, 0) &&
        WinHttpSendRequest(request, WINHTTP_NO_ADDITIONAL_HEADERS, 0, WINHTTP_NO_REQUEST_DATA, 0, 0, 0) &&
        WinHttpReceiveResponse(request, nullptr)) {
        socket = WinHttpWebSocketCompleteUpgrade(request, 0);
    }
    CloseHeld();  // the request: the socket stands alone
    if (socket && !Hold(socket)) {
        WinHttpCloseHandle(socket);
        return nullptr;
    }
    return socket;
}

void DiscordAccount::Read(HINTERNET socket) {
    std::string message;
    std::vector<char> chunk(16 * 1024);
    int closeCode = 0;
    while (message.size() < kMaxMessageBytes) {
        DWORD read = 0;
        WINHTTP_WEB_SOCKET_BUFFER_TYPE type{};
        if (WinHttpWebSocketReceive(socket, chunk.data(), static_cast<DWORD>(chunk.size()), &read, &type) != NO_ERROR) {
            break;
        }
        if (type == WINHTTP_WEB_SOCKET_CLOSE_BUFFER_TYPE) {
            USHORT code = 0;
            BYTE reason[128];
            DWORD length = 0;
            if (WinHttpWebSocketQueryCloseStatus(socket, &code, reason, sizeof reason, &length) == NO_ERROR) {
                closeCode = code;
            }
            break;
        }
        message.append(chunk.data(), read);
        if (type != WINHTTP_WEB_SOCKET_UTF8_MESSAGE_BUFFER_TYPE) continue;  // a fragment: more to come
        {
            std::lock_guard<std::mutex> guard(m_mutex);
            m_inbox.messages.push_back(std::move(message));
        }
        message.clear();
        m_wake.notify_all();
    }
    {
        std::lock_guard<std::mutex> guard(m_mutex);
        m_inbox.closed = true;
        m_inbox.closeCode = closeCode;
    }
    m_wake.notify_all();
}

bool DiscordAccount::Send(HINTERNET socket, const std::string& text) {
    return WinHttpWebSocketSend(socket, WINHTTP_WEB_SOCKET_UTF8_MESSAGE_BUFFER_TYPE, const_cast<char*>(text.data()),
                                static_cast<DWORD>(text.size())) == NO_ERROR;
}

AccountState DiscordAccount::Converse(const std::string& token) {
    {
        std::lock_guard<std::mutex> guard(m_mutex);
        m_inbox = Inbox();
        m_dirty = true;  // a new line knows nothing yet
    }
    Parents parents;
    HINTERNET socket = Open(parents);
    if (!socket) return AccountState::Network;
    std::thread reader([this, socket] { Read(socket); });

    discord::GatewaySession session(token, Now(), m_options.minGapMs);
    AccountState end = AccountState::Network;
    std::optional<int64_t> idleSince;
    bool told = false;
    while (true) {
        std::deque<std::string> received;
        std::vector<std::string> out;
        bool closed = false;
        int closeCode = 0;
        {
            std::unique_lock<std::mutex> lock(m_mutex);
            int64_t until = session.NextTick();
            if (idleSince) until = std::min(until, *idleSince + m_options.idleMs);
            m_wake.wait_for(lock, std::chrono::milliseconds(std::max<int64_t>(until - Now(), 0)), [&] {
                return m_stop || m_dirty || m_inbox.closed || !m_inbox.messages.empty() || m_token != token;
            });
            received.swap(m_inbox.messages);
            closed = m_inbox.closed;
            closeCode = m_inbox.closeCode;
            if (m_stop || m_token != token) {
                end = AccountState::Off;  // ended from here; another token gets its own connection
                break;
            }
            if (m_dirty) {
                session.Show(m_presence);
                m_dirty = false;
            }
            if (m_shown) idleSince.reset();
            else if (!idleSince) idleSince = Now();
        }
        for (const std::string& message : received) session.Receive(message, Now(), out);
        session.Tick(Now(), out);
        if (session.ready() && !told) {
            told = true;
            {
                std::lock_guard<std::mutex> guard(m_mutex);
                m_state = AccountState::Online;
                m_user = session.user();
            }
            m_journal.Write(i18n::Text("discord.signedIn"));
        }
        bool broken = false;
        for (const std::string& message : out) broken = broken || !Send(socket, message);
        if (closed) {
            end = discord::StateAfterClose(closeCode);
            break;
        }
        if (session.over() || broken) {
            // A refusal closes the line while a message is on its way out: the reader has the reason a moment later.
            std::unique_lock<std::mutex> lock(m_mutex);
            if (broken && m_wake.wait_for(lock, std::chrono::seconds(2), [this] { return m_stop || m_inbox.closed; })) {
                end = discord::StateAfterClose(m_inbox.closeCode);
            }
            break;
        }
        if (idleSince && Now() >= *idleSince + m_options.idleMs) {
            end = AccountState::Off;
            break;
        }
    }
    // Says goodbye, so that the account goes off at once; the reader ends with the answer, or with the handle.
    WinHttpWebSocketShutdown(socket, WINHTTP_WEB_SOCKET_SUCCESS_CLOSE_STATUS, nullptr, 0);
    {
        std::unique_lock<std::mutex> lock(m_mutex);
        m_wake.wait_for(lock, std::chrono::milliseconds(500), [this] { return m_inbox.closed; });
    }
    CloseHeld();
    reader.join();
    return end;
}

std::optional<std::string> ProtectForUser(const std::string& text) {
    DATA_BLOB in{static_cast<DWORD>(text.size()), reinterpret_cast<BYTE*>(const_cast<char*>(text.data()))};
    DATA_BLOB out{};
    if (!CryptProtectData(&in, L"Jam", nullptr, nullptr, nullptr, CRYPTPROTECT_UI_FORBIDDEN, &out)) return std::nullopt;
    std::string result = Base64Encode({reinterpret_cast<const char*>(out.pbData), out.cbData});
    LocalFree(out.pbData);
    return result;
}

std::optional<std::string> UnprotectForUser(const std::string& text) {
    std::optional<std::string> bytes = Base64Decode(text);
    if (!bytes || bytes->empty()) return std::nullopt;
    DATA_BLOB in{static_cast<DWORD>(bytes->size()), reinterpret_cast<BYTE*>(bytes->data())};
    DATA_BLOB out{};
    if (!CryptUnprotectData(&in, nullptr, nullptr, nullptr, nullptr, CRYPTPROTECT_UI_FORBIDDEN, &out)) return std::nullopt;
    std::string result(reinterpret_cast<const char*>(out.pbData), out.cbData);
    SecureZeroMemory(out.pbData, out.cbData);
    LocalFree(out.pbData);
    return result;
}

}  // namespace ampify::win
