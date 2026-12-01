#pragma once

#include <string>
#include <string_view>

// generic 번역 조회용 공백 정규화 도우미.
// ASCII 공백류(space, \t, \n, \r, \v, \f)와 전각 공백(U+3000, UTF-8 E3 80 80)을 공백으로 취급한다.
namespace HoshimiLocal::TextWhitespace {
    inline bool IsAsciiWhitespace(unsigned char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\v' || c == '\f';
    }

    // pos 위치에서 시작하는 공백 문자의 바이트 길이 (공백이 아니면 0)
    inline size_t WhitespaceLengthAt(std::string_view text, size_t pos) {
        const auto c = static_cast<unsigned char>(text[pos]);
        if (IsAsciiWhitespace(c)) return 1;
        if (c == 0xE3 && pos + 2 < text.size() &&
            static_cast<unsigned char>(text[pos + 1]) == 0x80 &&
            static_cast<unsigned char>(text[pos + 2]) == 0x80) {
            return 3;
        }
        return 0;
    }

    // end(미포함) 직전에서 끝나는 공백 문자의 바이트 길이 (공백이 아니면 0)
    inline size_t WhitespaceLengthBefore(std::string_view text, size_t begin, size_t end) {
        if (end <= begin) return 0;
        if (IsAsciiWhitespace(static_cast<unsigned char>(text[end - 1]))) return 1;
        if (end - begin >= 3 &&
            static_cast<unsigned char>(text[end - 3]) == 0xE3 &&
            static_cast<unsigned char>(text[end - 2]) == 0x80 &&
            static_cast<unsigned char>(text[end - 1]) == 0x80) {
            return 3;
        }
        return 0;
    }

    struct OuterParts {
        std::string_view prefix;
        std::string_view core;
        std::string_view suffix;
    };

    // 앞뒤 공백/줄바꿈과 본문을 분리한다. 반환된 view는 text의 수명에 묶인다.
    inline OuterParts SplitOuterWhitespace(std::string_view text) {
        size_t begin = 0;
        while (begin < text.size()) {
            const auto length = WhitespaceLengthAt(text, begin);
            if (length == 0) break;
            begin += length;
        }
        size_t end = text.size();
        while (end > begin) {
            const auto length = WhitespaceLengthBefore(text, begin, end);
            if (length == 0) break;
            end -= length;
        }
        return {text.substr(0, begin), text.substr(begin, end - begin), text.substr(end)};
    }

    // 모든 공백/줄바꿈을 제거한 문자열
    inline std::string RemoveWhitespace(std::string_view text) {
        std::string result;
        result.reserve(text.size());
        size_t pos = 0;
        while (pos < text.size()) {
            const auto length = WhitespaceLengthAt(text, pos);
            if (length > 0) {
                pos += length;
                continue;
            }
            result.push_back(text[pos]);
            pos++;
        }
        return result;
    }
}
