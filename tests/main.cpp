#include <exception>

#include "test.hpp"

// With an argument, only the tests whose name holds it run.
int main(int argc, char** argv) {
    const std::string only = argc > 1 ? argv[1] : "";
    int passed = 0;
    int skipped = 0;
    int ran = 0;
    for (const ampify::test::Case& test : ampify::test::Cases()) {
        if (test.name.find(only) == std::string::npos) continue;
        ran++;
        int failuresBefore = ampify::test::Failures();
        try {
            test.run();
        } catch (const ampify::test::StopCase&) {
            // REQUIRE already reported the failure
        } catch (const ampify::test::SkipCase& skip) {
            std::cerr << "SKIPPED: " << test.name << ": " << skip.reason << '\n';
            skipped++;
            continue;
        } catch (const std::exception& error) {
            ampify::test::ReportFailure(test.name.c_str(), 0, std::string("exception: ") + error.what());
        } catch (...) {
            ampify::test::ReportFailure(test.name.c_str(), 0, "unknown exception");
        }

        if (ampify::test::Failures() == failuresBefore) {
            passed++;
        } else {
            std::cerr << "FAILED: " << test.name << '\n';
        }
    }

    std::cout << passed << " / " << ran << " tests passed";
    if (skipped > 0) std::cout << ", " << skipped << " skipped";
    std::cout << '\n';
    return ampify::test::Failures() == 0 && ran > 0 ? 0 : 1;
}
