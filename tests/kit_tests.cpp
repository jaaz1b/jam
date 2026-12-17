#include <filesystem>
#include <fstream>
#include <iterator>
#include <string>
#include <vector>

#include "../src/core/kit_layout.hpp"
#include "../src/core/natives/kit.hpp"
#include "support.hpp"
#include "test.hpp"

namespace {

namespace fs = std::filesystem;

std::string ReadAll(const fs::path& file) {
    std::ifstream in(file);
    return {std::istreambuf_iterator<char>(in), std::istreambuf_iterator<char>()};
}

}  // namespace

TEST_CASE(KitLayout_InstalledFilesAreTheFourTheInstallerCopies) {
    std::vector<std::string_view> files = ampify::InstalledFiles();
    CHECK(files.size() == 4);
    CHECK(files[0] == "ampify_launcher.exe");
    CHECK(files[1] == "ampify_kernel.dll");
    CHECK(files[2] == "jam_setup.exe");
    CHECK(files[3] == "ampify.exe");  // beside the kernel: the Marketplace page runs it (Ampify.kit.run)
}

TEST_CASE(KitLayout_AnUpdateLeavesOldCopiesAndTheTextFilesOfItsPackage) {
    // What `ampify update --apply` leaves in the install folder, and the uninstaller then removes.
    CHECK(ampify::IsUpdateLeftover("ampify.exe.old"));
    CHECK(ampify::IsUpdateLeftover("ampify_launcher.exe.1.old"));
    CHECK(ampify::IsUpdateLeftover("ampify_kernel.dll.last.old"));
    CHECK(ampify::IsUpdateLeftover("AMPIFY_SETUP.EXE.OLD"));
    CHECK(ampify::IsUpdateLeftover("BUILD_INFO.txt"));
    CHECK(ampify::IsUpdateLeftover("README.txt"));
    CHECK(ampify::IsUpdateLeftover("SHA256SUMS.txt"));
    // Nothing else of the folder: not the programs, not a file of the user's.
    CHECK(!ampify::IsUpdateLeftover("ampify.exe"));
    CHECK(!ampify::IsUpdateLeftover("ampify_kernel.dll"));
    CHECK(!ampify::IsUpdateLeftover("notes.txt"));
    CHECK(!ampify::IsUpdateLeftover("old"));
    CHECK(!ampify::IsUpdateLeftover(".old"));
    CHECK(!ampify::IsUpdateLeftover("folder.old.txt"));
    CHECK(!ampify::IsUpdateLeftover(""));
}

TEST_CASE(KitLayout_OnlyTheDataFolderCanBeRemovedWholesale) {
    CHECK(ampify::IsKitDataFolder("C:\\Users\\Sam\\JamMusic"));
    CHECK(ampify::IsKitDataFolder("C:\\Users\\Sam\\JamMusic\\"));
    CHECK(ampify::IsKitDataFolder("C:/Users/User/jammusic"));

    // The parent folder, a subfolder, or a folder with a similar name must never pass.
    CHECK(!ampify::IsKitDataFolder("C:\\Users\\Sam"));
    CHECK(!ampify::IsKitDataFolder("C:\\Users\\Sam\\JamMusic\\logs"));
    CHECK(!ampify::IsKitDataFolder("C:\\Users\\Sam\\JamMusicOld"));
    CHECK(!ampify::IsKitDataFolder("C:\\"));
    CHECK(!ampify::IsKitDataFolder(""));
}

TEST_CASE(KitLayout_JamShipsItsButtonItsExtensionsAndItsThemes) {
    for (const char* extension : {"jam-discord", "jam-lastfm", "playback-guard"}) {
        CHECK(ampify::IsBundledElement("extensions", extension));
        CHECK(ampify::IsOnByDefault("extensions", extension));
    }
    CHECK(ampify::IsBundledElement("apps", "jam-menu") && ampify::IsOnByDefault("apps", "jam-menu"));
    CHECK(ampify::IsFirstParty("jam-menu"));  // its sidebar entry stands for the settings page
    CHECK(ampify::IsBundledElement("themes", "jam") && ampify::IsBundledElement("themes", "jam-oled"));
    CHECK(ampify::BundledElements().size() >= 20);
    for (const char* dropped : {"marketplace", "now-playing", "automix", "atmos-leveler"}) {
        CHECK(!ampify::IsBundledElement("apps", dropped) && !ampify::IsBundledElement("extensions", dropped));
    }
    CHECK(ampify::IsBuiltInExtension("atmos-leveler") && !ampify::IsOnByDefault("extensions", "atmos-leveler"));
    CHECK(!ampify::IsOnByDefault("extensions", "community-thing"));
    CHECK(ampify::CatalogStarters().empty());  // nothing comes from a catalog
}

TEST_CASE(KitLayout_JamDefaultsFillOnlyWhatIsMissing) {
    ampify::Settings settings;
    settings.Set("theme.active", "none");
    settings.Set("apple.close", "quit");
    CHECK(ampify::FillJamDefaults(settings) > 0);
    CHECK(settings.GetString("theme.active", "") == "none" && settings.GetString("apple.close", "") == "quit");
    CHECK(settings.GetString("discord.enabled", "") == "1" && settings.GetString("theme.glass", "") == "eco");
    CHECK(settings.GetString("kit_update", "") == "off");
    CHECK(ampify::FillJamDefaults(settings) == 0);
}

TEST_CASE(KitLayout_InstallReplacesTheBundledElementsWithThePackagedOnes) {
    ampify::test::ScratchDir root("bundled-install");
    fs::path package = root / "package";
    fs::path kit = root / "kit";
    for (std::string_view element : ampify::BundledElements()) {
        fs::create_directories(package / "examples" / fs::path(element));
        std::ofstream(package / "examples" / fs::path(element) / "manifest.json") << "{}";
        std::ofstream(package / "examples" / fs::path(element) / "main.js") << "new";
    }
    // An older copy: its main.js differs, and it has a file the new one dropped.
    fs::create_directories(kit / "apps" / "jam-menu");
    std::ofstream(kit / "apps" / "jam-menu" / "main.js") << "old";
    std::ofstream(kit / "apps" / "jam-menu" / "dropped.js") << "old";

    CHECK(ampify::InstallBundledElements(package, kit).empty());
    CHECK(ReadAll(kit / "apps" / "jam-menu" / "main.js") == "new");
    CHECK(!fs::exists(kit / "apps" / "jam-menu" / "dropped.js"));
    CHECK(ReadAll(kit / "extensions" / "playback-guard" / "main.js") == "new");  // a first install gets it too
    CHECK(!fs::exists(kit / "extensions" / "now-playing"));  // the catalog's, installed at the first start
}

TEST_CASE(KitLayout_ABundledElementMissingFromThePackageIsReportedAndKept) {
    ampify::test::ScratchDir root("bundled-missing");
    fs::create_directories(root / "package");  // a build folder: no examples
    fs::create_directories(root / "kit" / "apps" / "jam-menu");
    std::ofstream(root / "kit" / "apps" / "jam-menu" / "main.js") << "old";

    std::vector<std::string> failures = ampify::InstallBundledElements(root / "package", root / "kit");
    CHECK(failures.size() == ampify::BundledElements().size());
    CHECK(!failures.empty() && failures[0] == "apps/jam-menu: not in the package");
    CHECK(ReadAll(root / "kit" / "apps" / "jam-menu" / "main.js") == "old");
}

TEST_CASE(KitLayout_TheInstallFolderIsAddedToThePathOnce) {
    CHECK(ampify::PathWithFolder("", "C:\\A") == "C:\\A");
    CHECK(ampify::PathWithFolder("C:\\Windows;C:\\Tools", "C:\\A") == "C:\\Windows;C:\\Tools;C:\\A");
    // Already there, whatever the case or a trailing separator: the Path is left as it was.
    CHECK(ampify::PathWithFolder("C:\\Windows;c:\\a\\;C:\\Tools", "C:\\A") == "C:\\Windows;c:\\a\\;C:\\Tools");
    // Empty entries are not kept.
    CHECK(ampify::PathWithFolder("C:\\Windows;;", "C:\\A") == "C:\\Windows;C:\\A");
}

TEST_CASE(KitLayout_TheInstallFolderLeavesThePathAndNothingElse) {
    CHECK(ampify::PathWithoutFolder("C:\\Windows;C:\\A;C:\\Tools", "C:\\A") == "C:\\Windows;C:\\Tools");
    CHECK(ampify::PathWithoutFolder("C:\\a\\;C:\\Windows;C:\\A", "C:\\A") == "C:\\Windows");
    CHECK(ampify::PathWithoutFolder("C:\\Windows;C:\\AB", "C:\\A") == "C:\\Windows;C:\\AB");
    CHECK(ampify::PathWithoutFolder("C:\\A", "C:\\A").empty());
}
TEST_CASE(KitCommands_TheMarketplaceCanInstallRemoveAndChoose) {
    CHECK(ampify::IsKitCommandAllowed({"install", "spinning-artwork"}));
    CHECK(ampify::IsKitCommandAllowed({"remove", "spinning-artwork", "--yes"}));
    CHECK(ampify::IsKitCommandAllowed({"theme", "set", "glass", "--scheme", "Dark"}));
    CHECK(ampify::IsKitCommandAllowed({"list", "--json"}));
    CHECK(ampify::IsKitCommandAllowed({"market"}));
}

TEST_CASE(KitCommands_AnUpdateNeedsAnElementId) {
    // `update` alone would update Ampify itself: a page may only update one element.
    CHECK(!ampify::IsKitCommandAllowed({"update"}));
    CHECK(!ampify::IsKitCommandAllowed({"update", "--apply"}));
    CHECK(ampify::IsKitCommandAllowed({"update", "glass"}));
}

TEST_CASE(KitCommands_OnlyKnownCommandsPass) {
    CHECK(!ampify::IsKitCommandAllowed({}));
    CHECK(!ampify::IsKitCommandAllowed({"restore"}));
    CHECK(!ampify::IsKitCommandAllowed({"backup"}));
    CHECK(!ampify::IsKitCommandAllowed({"Install", "glass"}));
}

TEST_CASE(KitCommands_KitFolderOptionsStayOutOfAPage) {
    CHECK(!ampify::IsKitCommandAllowed({"list", "--kit-dir", "C:\\Other"}));
    CHECK(!ampify::IsKitCommandAllowed({"install", "glass", "--catalog", "https://example.com/c.json"}));
    CHECK(!ampify::IsKitCommandAllowed({"list", "--install-dir=C:\\Other"}));
}

TEST_CASE(KitCommands_SizeLimitsAreEnforced) {
    CHECK(ampify::IsKitCommandAllowed({"list", "a", "b", "c", "d", "e", "f", "g"}));       // 8 arguments: the most
    CHECK(!ampify::IsKitCommandAllowed({"list", "a", "b", "c", "d", "e", "f", "g", "h"}));  // 9: refused
    CHECK(!ampify::IsKitCommandAllowed({"list", ""}));                                   // empty argument
    CHECK(ampify::IsKitCommandAllowed({"list", std::string(200, 'x')}));
    CHECK(!ampify::IsKitCommandAllowed({"list", std::string(201, 'x')}));
}
