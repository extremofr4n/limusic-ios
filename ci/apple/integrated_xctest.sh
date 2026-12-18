# shellcheck shell=bash
# GPL-3.0. Shared by the independent probe and app XCTest suites.

# Exit status and result extraction are independent evidence. Missing/corrupt
# bundles and tool errors never count as a pass.
# The entry point provides run_logged, bounded, simulator and pipeline_dir.
# shellcheck disable=SC2154
run_xctest() {
    local results="$1" test_run="$2" bundle="$3" suite="$4" seconds="$5" host="$6"
    local test_exit=0 status
    local launch=(env)
    if [ "$host" = isolated ]; then launch+=(TEST_RUNNER_LIMUSIC_AUDIO_TEST_HOST=1); fi
    mkdir -p "$results"
    run_logged "$seconds" "$results/test.log" "${launch[@]}" xcodebuild \
        -xctestrun "$test_run" -destination "platform=iOS Simulator,id=$simulator" \
        -parallel-testing-enabled NO -maximum-concurrent-test-simulator-destinations 1 \
        -only-testing:"$bundle/$suite" -resultBundlePath "$results/Results.xcresult" \
        test-without-building || test_exit=$?
    printf '%s\n' "$test_exit" > "$results/xcodebuild-exit.txt"
    if [ "$test_exit" -eq 124 ]; then
        printf 'timed_out\n' > "$results/status.txt"
        return 1
    fi
    status=result_unavailable
    if [ -f "$results/Results.xcresult/Info.plist" ]; then
        if "${bounded[@]}" 15 xcrun xcresulttool get test-results summary \
            --path "$results/Results.xcresult" > "$results/summary.tmp" 2> "$results/xcresulttool.log"; then
            mv "$results/summary.tmp" "$results/summary.json"
            if python3 "$pipeline_dir/swift_feature_results.py" check "$suite" "$results/summary.json" \
                >> "$results/xcresulttool.log" 2>&1; then
                status=failed
                if [ "$test_exit" -eq 0 ]; then status=passed; fi
            else
                status=failed_or_invalid_tests
            fi
        else
            rm -f "$results/summary.tmp"
            cat "$results/xcresulttool.log" >&2
        fi
    else
        printf 'No completed result bundle. Inspect test.log and xcodebuild-exit.txt.\n' > "$results/xcresulttool.log"
    fi
    printf '%s\n' "$status" > "$results/status.txt"
    [ "$status" = passed ]
}

test_run_file() {
    local products="$1"
    local runs=("$products"/*.xctestrun)
    if [ "${#runs[@]}" -ne 1 ] || [ ! -s "${runs[0]}" ]; then
        printf 'Expected exactly one xctestrun in %s\n' "$products" >&2
        return 1
    fi
    printf '%s\n' "${runs[0]}"
}
