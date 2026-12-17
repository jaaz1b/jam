# Module discord: Ampify.discord (Rich Presence). On the account itself: the messages in src/core/discord_gateway.*, the
# connection in src/win/discord_account.*. Through the Discord program: portable framing in src/core/discord_frame.*, the
# pipe client in src/win/discord_ipc.*.
list(APPEND AMPIFY_CORE_SOURCES src/core/discord_frame.cpp src/core/discord_gateway.cpp
     src/core/prelude/discord.cpp src/core/natives/discord.cpp)
list(APPEND AMPIFY_WIN_SOURCES src/win/discord_ipc.cpp src/win/discord_account.cpp)
list(APPEND AMPIFY_TESTS_SOURCES tests/discord_tests.cpp)
list(APPEND AMPIFY_TESTS_WIN_SOURCES tests/win_discord_account_tests.cpp)
