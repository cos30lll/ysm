#include "../nativeRuntime/version/GameVersion.h"
#include <cassert>
#include <fstream>
#include <iterator>

int main(int argc, char** argv) {
    assert(argc == 2);
    std::ifstream input(argv[1]);
    assert(input);
    std::string text{std::istreambuf_iterator<char>(input), {}};
    GameVersion config;
    std::string error;
    assert(parseGameVersion("1.19.70.02", text, config, error));
    assert(!parseGameVersion("1.19.70.2", text, config, error));
    assert(!parseGameVersion("1.19.70.02", text + "\nunknownKey=1\n", config, error));
    assert(!parseGameVersion("1.19.70.02", text + "\nupdateGame=0x4\n", config, error));
    auto altered = [&](std::string key, std::string value) {
        std::string result = text;
        const size_t first = result.find("\n" + key + "=") + 1;
        assert(first != 0);
        result.replace(first, result.find('\n', first) - first, value);
        return result;
    };
    assert(!parseGameVersion("1.19.70.02", altered("updateGame", ""), config, error));
    assert(!parseGameVersion("1.19.70.02", altered("updateGame", "updateGame=0x3"), config, error));
    assert(!parseGameVersion("1.19.70.02", altered("getActorFlagSlot", "getActorFlagSlot=0x1"), config, error));
    assert(!parseGameVersion("1.19.70.02", altered("boneBytes", "boneBytes=0x0"), config, error));
    assert(!parseGameVersion("1.19.70.02", altered("buildId", "buildId=xyz"), config, error));
    assert(!parseGameVersion("1.19.70.02", altered("preConfigureBytes", "preConfigureBytes=01"), config, error));
    // 使用修改后的配置重新解析，证明字段从所选文件读取，失败后先前结果仍可用。
    auto modified = altered("updateGame", "updateGame=0x4");
    assert(config.updateGame != 4);
    assert(parseGameVersion("1.19.70.02", modified, config, error));
    assert(config.updateGame == 4 && config.getActorFlagSlot == 0);
}
