// Header-only helpers with no llama.cpp dependency so they can be unit-tested on the host.
#pragma once
#include <string>

namespace tolba {

// True when `s` contains a complete top-level JSON object. String and escape aware.
inline bool json_object_closed(const std::string &s) {
    int depth = 0;
    bool in_str = false, esc = false, started = false;
    for (char c : s) {
        if (in_str) {
            if (esc) esc = false;
            else if (c == '\\') esc = true;
            else if (c == '"') in_str = false;
            continue;
        }
        if (c == '"') { in_str = true; continue; }
        if (c == '{') { depth++; started = true; }
        else if (c == '}') {
            if (depth > 0) depth--;
            if (started && depth == 0) return true;
        }
    }
    return false;
}

}  // namespace tolba
