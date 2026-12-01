// Host test: g++ -std=c++17 -I app/src/main/cpp scripts/llm/test_json_util.cpp -o /tmp/tj && /tmp/tj
#include <cassert>
#include <cstdio>
#include "tolba_json_util.h"
using tolba::json_object_closed;
int main() {
    assert(!json_object_closed(""));
    assert(!json_object_closed("{"));
    assert(!json_object_closed("{\"a\": 1"));
    assert(json_object_closed("{\"a\": 1}"));
    assert(json_object_closed("  {\"a\": {\"b\": [1,2]}} trailing"));
    assert(!json_object_closed("{\"a\": {\"b\": 1}"));
    assert(!json_object_closed("{\"a\": \"}\""));            // brace inside a string
    assert(json_object_closed("{\"a\": \"}\"}"));
    assert(!json_object_closed("{\"a\": \"\\\"}\""));        // escaped quote keeps string open
    assert(json_object_closed("{\"k\": \"\xd9\x81\xd8\xa7\xd8\xaa\xd9\x88\xd8\xb1\xd8\xa9\"}")); // Arabic UTF-8
    assert(!json_object_closed("}"));
    std::puts("json_util ok");
    return 0;
}
