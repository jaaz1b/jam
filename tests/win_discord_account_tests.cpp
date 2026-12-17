// Windows only: the account's connection to Discord (src/win/discord_account.*) against a gateway of our own on
// 127.0.0.1, which speaks WebSocket, and the protection of the tokens.
#include <winsock2.h>
#include <ws2tcpip.h>
#include <windows.h>
#include <bcrypt.h>

#include <chrono>
#include <functional>
#include <mutex>
#include <optional>
#include <sstream>
#include <string>
#include <thread>
#include <vector>

#include "../src/core/base64.hpp"
#include "../src/win/discord_account.hpp"
#include "test.hpp"

namespace {

using namespace std::chrono_literals;
using ampify::discord::AccountState;
using ampify::win::DiscordAccount;

bool Eventually(const std::function<bool()>& done, std::chrono::milliseconds limit = 8000ms) {
    auto deadline = std::chrono::steady_clock::now() + limit;
    while (!done()) {
        if (std::chrono::steady_clock::now() >= deadline) return false;
        std::this_thread::sleep_for(10ms);
    }
    return true;
}

std::string Sha1(const std::string& text) {
    BCRYPT_ALG_HANDLE algorithm = nullptr;
    unsigned char digest[20] = {};
    if (BCryptOpenAlgorithmProvider(&algorithm, BCRYPT_SHA1_ALGORITHM, nullptr, 0) != 0) return {};
    BCRYPT_HASH_HANDLE hash = nullptr;
    if (BCryptCreateHash(algorithm, &hash, nullptr, 0, nullptr, 0, 0) == 0) {
        BCryptHashData(hash, reinterpret_cast<PUCHAR>(const_cast<char*>(text.data())), static_cast<ULONG>(text.size()), 0);
        BCryptFinishHash(hash, digest, sizeof digest, 0);
        BCryptDestroyHash(hash);
    }
    BCryptCloseAlgorithmProvider(algorithm, 0);
    return {reinterpret_cast<const char*>(digest), sizeof digest};
}

// Discord's side: says hello, then READY after the identify, or closes with `refuseWith`. Keeps what it is sent.
class Gateway {
public:
    explicit Gateway(int refuseWith = 0) : m_refuseWith(refuseWith) {
        WSADATA data;
        WSAStartup(MAKEWORD(2, 2), &data);
        m_listener = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
        sockaddr_in address{};
        address.sin_family = AF_INET;
        address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        bind(m_listener, reinterpret_cast<sockaddr*>(&address), sizeof address);
        listen(m_listener, 4);
        int size = sizeof address;
        getsockname(m_listener, reinterpret_cast<sockaddr*>(&address), &size);
        port = ntohs(address.sin_port);
        m_thread = std::thread([this] { Run(); });
    }
    ~Gateway() {
        closesocket(m_listener);
        m_thread.join();
        WSACleanup();
    }

    std::vector<std::string> received() {
        std::lock_guard<std::mutex> guard(m_mutex);
        return m_received;
    }
    int connections() {
        std::lock_guard<std::mutex> guard(m_mutex);
        return m_connections;
    }
    bool open() {
        std::lock_guard<std::mutex> guard(m_mutex);
        return m_open;
    }

    uint16_t port = 0;

private:
    static bool ReadBytes(SOCKET client, char* into, size_t count) {
        while (count > 0) {
            int got = recv(client, into, static_cast<int>(count), 0);
            if (got <= 0) return false;
            into += got;
            count -= static_cast<size_t>(got);
        }
        return true;
    }
    static void SendAll(SOCKET client, const std::string& bytes) {
        send(client, bytes.data(), static_cast<int>(bytes.size()), 0);
    }
    static void SendText(SOCKET client, const std::string& text) {  // shorter than 126 bytes
        SendAll(client, std::string{'\x81', static_cast<char>(text.size())} + text);
    }

    // The next frame as (opcode, text), unmasked; nullopt when the client went away.
    static std::optional<std::pair<int, std::string>> ReadFrame(SOCKET client) {
        unsigned char head[2];
        if (!ReadBytes(client, reinterpret_cast<char*>(head), 2)) return std::nullopt;
        size_t length = head[1] & 0x7F;
        if (length == 126) {
            unsigned char more[2];
            if (!ReadBytes(client, reinterpret_cast<char*>(more), 2)) return std::nullopt;
            length = static_cast<size_t>(more[0]) << 8 | more[1];
        }
        char mask[4];
        if (!ReadBytes(client, mask, 4)) return std::nullopt;
        std::string text(length, '\0');
        if (length > 0 && !ReadBytes(client, text.data(), length)) return std::nullopt;
        for (size_t i = 0; i < length; i++) text[i] = static_cast<char>(text[i] ^ mask[i % 4]);
        return std::pair{head[0] & 0x0F, text};
    }

    void Run() {
        while (true) {
            SOCKET client = accept(m_listener, nullptr, nullptr);
            if (client == INVALID_SOCKET) return;
            Serve(client);
            closesocket(client);
            std::lock_guard<std::mutex> guard(m_mutex);
            m_open = false;
        }
    }

    void Serve(SOCKET client) {
        std::string request;
        char c = 0;
        while (request.find("\r\n\r\n") == std::string::npos) {
            if (!ReadBytes(client, &c, 1)) return;
            request += c;
        }
        const std::string name = "Sec-WebSocket-Key: ";
        size_t at = request.find(name);
        if (at == std::string::npos) return;
        at += name.size();
        std::string key = request.substr(at, request.find("\r\n", at) - at);
        SendAll(client, "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                        "Sec-WebSocket-Accept: " + ampify::Base64Encode(Sha1(key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11")) +
                            "\r\n\r\n");
        {
            std::lock_guard<std::mutex> guard(m_mutex);
            m_connections++;
            m_open = true;
        }
        SendText(client, R"({"op":10,"d":{"heartbeat_interval":1000}})");
        while (auto frame = ReadFrame(client)) {
            if (frame->first == 8) {  // the goodbye, answered as it came
                SendAll(client, std::string{'\x88', static_cast<char>(frame->second.size())} + frame->second);
                return;
            }
            if (frame->first != 1) continue;
            {
                std::lock_guard<std::mutex> guard(m_mutex);
                m_received.push_back(frame->second);
            }
            if (frame->second.rfind(R"({"op":1,)", 0) == 0) SendText(client, R"({"op":11})");
            if (frame->second.rfind(R"({"op":2,)", 0) == 0) {
                if (m_refuseWith != 0) {
                    SendAll(client, {'\x88', 2, static_cast<char>(m_refuseWith >> 8), static_cast<char>(m_refuseWith & 0xFF)});
                    ReadFrame(client);
                    return;
                }
                SendText(client, R"({"op":0,"s":1,"t":"READY","d":{"user":{"username":"zoe"}}})");
            }
        }
    }

    int m_refuseWith;
    SOCKET m_listener = INVALID_SOCKET;
    std::thread m_thread;
    std::mutex m_mutex;
    std::vector<std::string> m_received;
    int m_connections = 0;
    bool m_open = false;
};

DiscordAccount::Options Local(const Gateway& gateway) {
    DiscordAccount::Options options;
    options.host = L"127.0.0.1";
    options.port = gateway.port;
    options.secure = false;
    options.minGapMs = 100;
    options.idleMs = 500;
    options.firstRetryMs = 100;
    return options;
}

size_t CountOf(const std::vector<std::string>& messages, const std::string& start) {
    size_t count = 0;
    for (const std::string& message : messages) count += message.rfind(start, 0) == 0;
    return count;
}

}  // namespace

TEST_CASE(WinDiscordAccount_SignsInShowsKeepsAliveAndLeavesWhenIdle) {
    Gateway gateway;
    std::ostringstream log;
    ampify::Journal journal(log, [] { return std::string("t"); });
    {
        DiscordAccount account(journal, Local(gateway));
        CHECK(account.state() == AccountState::Off && gateway.connections() == 0);
        account.Show("tok", R"({"op":3,"d":"one"})");
        CHECK(Eventually([&] { return CountOf(gateway.received(), R"({"op":3,"d":"one"})") == 1; }));
        CHECK(Eventually([&] { return account.state() == AccountState::Online; }));
        CHECK(account.user() == "zoe");
        std::vector<std::string> received = gateway.received();
        CHECK(!received.empty() && received[0].find(R"("token":"Bearer tok")") != std::string::npos);

        // Alive well past the heartbeat interval, on the same connection.
        CHECK(Eventually([&] { return CountOf(gateway.received(), R"({"op":1,)") >= 3; }));
        account.Show("tok", R"({"op":3,"d":"two"})");
        CHECK(Eventually([&] { return CountOf(gateway.received(), R"({"op":3,"d":"two"})") == 1; }));
        CHECK(gateway.connections() == 1);

        account.Clear();
        CHECK(Eventually([&] { return CountOf(gateway.received(), R"({"op":3,"d":{"since":0,"activities":[])") == 1; }));
        CHECK(Eventually([&] { return !gateway.open() && account.state() == AccountState::Off; }));

        account.Show("tok", R"({"op":3,"d":"three"})");
        CHECK(Eventually([&] { return CountOf(gateway.received(), R"({"op":3,"d":"three"})") == 1; }));
        CHECK(gateway.connections() == 2);
    }
    CHECK(Eventually([&] { return !gateway.open(); }));
}

TEST_CASE(WinDiscordAccount_ARefusedTokenIsNotTriedAgain) {
    Gateway gateway(4004);
    std::ostringstream log;
    ampify::Journal journal(log, [] { return std::string("t"); });
    DiscordAccount account(journal, Local(gateway));
    account.Show("bad", R"({"op":3,"d":"one"})");
    CHECK(Eventually([&] { return account.state() == AccountState::Token; }));
    account.Show("bad", R"({"op":3,"d":"two"})");
    std::this_thread::sleep_for(500ms);
    CHECK(gateway.connections() == 1);
    account.Show("another", R"({"op":3,"d":"two"})");
    CHECK(Eventually([&] { return gateway.connections() == 2; }));
}

TEST_CASE(WinDiscordAccount_NobodyThereIsTriedAgainAndAStopIsQuick) {
    DiscordAccount::Options options;
    {
        Gateway gone;
        options = Local(gone);
    }
    std::ostringstream log;
    ampify::Journal journal(log, [] { return std::string("t"); });
    auto start = std::chrono::steady_clock::now();
    {
        DiscordAccount account(journal, options);
        account.Show("tok", "{}");
        CHECK(Eventually([&] { return account.state() == AccountState::Network; }));
        start = std::chrono::steady_clock::now();
    }
    CHECK(std::chrono::steady_clock::now() - start < 6000ms);
}

TEST_CASE(WinDiscordAccount_TokensAreProtectedForThisAccount) {
    std::optional<std::string> sealed = ampify::win::ProtectForUser("secret token");
    CHECK(sealed && sealed->find("secret") == std::string::npos);
    if (sealed) CHECK(ampify::win::UnprotectForUser(*sealed).value_or("") == "secret token");
    CHECK(!ampify::win::UnprotectForUser("bm90IHByb3RlY3RlZA=="));
    CHECK(!ampify::win::UnprotectForUser("not base64!"));
}
