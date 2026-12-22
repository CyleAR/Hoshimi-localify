#include "PhotoRequests.hpp"
#include "PhotoRequestPlan.hpp"
#include "Il2cppUtils.hpp"
#include "config/Config.hpp"
#include "Local.h"
#include <algorithm>
#include <filesystem>
#include <fstream>
#include <map>
#include <mutex>
#include <set>
#include <tuple>
#include <utility>
#include <vector>
#include <nlohmann/json.hpp>

namespace HoshimiLocal::PhotoRequests {
namespace {
    using String = UnityResolve::UnityType::String;
    using Method = Il2cppUtils::MethodInfo;

    std::mutex inventoryMutex;
    Inventory inventory;
    CostumeValidator validateCostume{};
    HairValidator validateHair{};

    std::mutex specialSceneMutex;
    SceneCatalog specialScenes;

    struct ServerPhotoActivityInfo {
        std::string id;
        std::string stageId;
        std::string motionSetId;
        std::string forceCostumeTypeId;
        std::set<std::string> costumeTypeIds;
        int actionType = 0;
        int spotCount = 0;
        int order = 0;
        bool isPermanent = false;
        std::set<std::string> impossibleCharacterIds;
    };
    std::mutex photoActivityMutex;
    std::vector<ServerPhotoActivityInfo> serverUnlockedPhotoActivities;
    std::set<std::string> unlockedHiddenPhotoActivityIds;

    struct ServerPhotoExpressionInfo {
        std::string id;
        std::string stageId;
        std::string forceCostumeTypeId;
        std::set<std::string> costumeTypeIds;
        std::set<int> characterAmounts;
        std::vector<std::pair<int, int>> stagePositions; // (number, possiblePhotoPoseType)
        int order = 0;
        bool isPermanent = false;
    };
    std::vector<ServerPhotoExpressionInfo> serverUnlockedPhotoExpressions;
    std::set<std::string> unlockedHiddenPhotoExpressionIds;

    std::mutex costumeRoomMutex;
    std::string activeCostumeRoomCharacterId;

    struct ActivityVisualRecord {
        std::string sceneId;
        std::map<std::string, std::pair<std::string, std::string>> outfits;
    };
    std::mutex activityVisualMutex;
    bool activityVisualLoaded = false;
    std::map<std::string, ActivityVisualRecord> activityVisuals;

    struct DeckVisualSlot {
        std::string cardId;
        std::string characterId;
        std::string costumeId;
        std::string hairId;
    };
    std::mutex deckVisualMutex;
    bool deckVisualLoaded = false;
    std::map<std::string, std::map<int, DeckVisualSlot>> deckVisuals;
    std::string activeLiveDeckKey;
    std::string selfPublicUserId;

    void LoadDeckVisualsLocked() {
        if (deckVisualLoaded) return;
        deckVisualLoaded = true;
        try {
            const auto path = Local::GetBasePath() / "deck-visual-outfits.json";
            std::ifstream input(path, std::ios::binary);
            if (!input) return;
            auto root = nlohmann::json::parse(input, nullptr, false);
            if (!root.is_object()) return;
            for (const auto& [deckKey, slots] : root.items()) {
                if (!slots.is_object()) continue;
                std::map<int, DeckVisualSlot> deckSlots;
                for (const auto& [posStr, entry] : slots.items()) {
                    if (!entry.is_object()) continue;
                    int pos = 0;
                    try { pos = std::stoi(posStr); } catch (...) { continue; }
                    DeckVisualSlot slot{
                        entry.value("cardId", ""),
                        entry.value("characterId", ""),
                        entry.value("costume", ""),
                        entry.value("hair", "")
                    };
                    if (!slot.cardId.empty() && (!slot.costumeId.empty() || !slot.hairId.empty())) {
                        deckSlots[pos] = std::move(slot);
                    }
                }
                if (!deckSlots.empty()) deckVisuals[deckKey] = std::move(deckSlots);
            }
        } catch (...) {
        }
    }

    void SaveDeckVisualsLocked() {
        try {
            nlohmann::json root = nlohmann::json::object();
            for (const auto& [deckKey, slots] : deckVisuals) {
                if (slots.empty()) continue;
                nlohmann::json slotsJson = nlohmann::json::object();
                for (const auto& [pos, slot] : slots) {
                    slotsJson[std::to_string(pos)] = {
                        {"cardId", slot.cardId},
                        {"characterId", slot.characterId},
                        {"costume", slot.costumeId},
                        {"hair", slot.hairId}
                    };
                }
                root[deckKey] = std::move(slotsJson);
            }
            const auto path = Local::GetBasePath() / "deck-visual-outfits.json";
            std::ofstream output(path, std::ios::binary | std::ios::trunc);
            if (output) output << root.dump(2);
        } catch (...) {
        }
    }

    void LoadActivityVisualsLocked() {
        if (activityVisualLoaded) return;
        activityVisualLoaded = true;
        try {
            const auto path = Local::GetBasePath() / "activity-visual-outfits.json";
            std::ifstream input(path, std::ios::binary);
            if (!input) return;
            auto root = nlohmann::json::parse(input, nullptr, false);
            if (!root.is_object()) return;
            for (const auto& [kind, entry] : root.items()) {
                if (!entry.is_object()) continue;
                ActivityVisualRecord record;
                record.sceneId = entry.value("sceneId", "");
                if (record.sceneId.empty()) continue;
                if (const auto it = entry.find("outfits"); it != entry.end() && it->is_object()) {
                    for (const auto& [cid, pair] : it->items()) {
                        if (!pair.is_object()) continue;
                        const auto costume = pair.value("costume", "");
                        const auto hair = pair.value("hair", "");
                        if (!cid.empty() && !costume.empty() && !hair.empty()) {
                            record.outfits[cid] = {costume, hair};
                        }
                    }
                }
                if (!record.outfits.empty()) activityVisuals[kind] = std::move(record);
            }
        } catch (...) {
        }
    }

    void SaveActivityVisualsLocked() {
        try {
            nlohmann::json root = nlohmann::json::object();
            for (const auto& [kind, record] : activityVisuals) {
                nlohmann::json outfits = nlohmann::json::object();
                for (const auto& [cid, pair] : record.outfits) {
                    outfits[cid] = {{"costume", pair.first}, {"hair", pair.second}};
                }
                root[kind] = {{"sceneId", record.sceneId}, {"outfits", std::move(outfits)}};
            }
            const auto path = Local::GetBasePath() / "activity-visual-outfits.json";
            std::ofstream output(path, std::ios::binary | std::ios::trunc);
            if (output) output << root.dump(2);
        } catch (...) {
        }
    }

    Method* MethodOf(void* object, const char* name, int arguments = 0) {
        if (!object) return nullptr;
        auto klass = Il2cppUtils::get_class_from_instance(object);
        return klass ? Il2cppUtils::il2cpp_class_get_method_from_name(klass, name, arguments) : nullptr;
    }

    template<class T = void*>
    T Get(void* object, const char* name) {
        auto method = MethodOf(object, name);
        return method ? reinterpret_cast<T (*)(void*, const Method*)>(method->methodPointer)(object, method) : T{};
    }

    template<class T>
    bool Set(void* object, const char* name, T value) {
        auto method = MethodOf(object, name, 1);
        if (!method) return false;
        reinterpret_cast<void (*)(void*, T, const Method*)>(method->methodPointer)(object, value, method);
        return true;
    }

    std::string Text(void* object, const char* getter) {
        auto value = Get<String*>(object, getter);
        return value ? value->ToString() : "";
    }

    bool SetText(void* object, const char* setter, const std::string& value) {
        return Set(object, setter, String::New(value));
    }

    // Read protobuf backing fields so UI hooks cannot contaminate ownership or restrictions.
    template<class T = void*>
    T Field(void* object, const char* name) {
        T value{};
        if (!object) return value;
        auto klass = Il2cppUtils::get_class_from_instance(object);
        auto field = UnityResolve::Invoke<void*>("il2cpp_class_get_field_from_name", klass, name);
        if (field) UnityResolve::Invoke<void>("il2cpp_field_get_value", object, field, &value);
        return value;
    }

    template<class T = void*>
    std::vector<T> Items(void* list) {
        std::vector<T> result;
        if (!list) return result;
        Il2cppUtils::Tools::CSListEditor<T> editor(list);
        const auto count = editor.get_Count();
        if (count < 0 || count > 100000) return result;
        for (int i = 0; i < count; ++i) result.push_back(editor.get_Item(i));
        return result;
    }

    std::vector<std::string> Strings(void* list) {
        std::vector<std::string> result;
        for (auto value : Items<String*>(list)) result.push_back(value ? value->ToString() : "");
        return result;
    }

    bool Replace(void* list, const std::vector<std::string>& values) {
        auto clear = MethodOf(list, "Clear");
        if (!clear || !MethodOf(list, "Add", 1)) return false;
        reinterpret_cast<void (*)(void*, const Method*)>(clear->methodPointer)(list, clear);
        Il2cppUtils::Tools::CSListEditor<String*> editor(list);
        for (const auto& value : values) editor.Add(String::New(value));
        return Strings(list) == values;
    }

    bool Contains(void* list, const std::string& value) {
        auto strings = Strings(list);
        return std::find(strings.begin(), strings.end(), value) != strings.end();
    }

    bool ContainsStr(const std::vector<std::string>& list, const std::string& value) {
        return std::find(list.begin(), list.end(), value) != list.end();
    }

    bool IsPhotoRequestName(const std::string& name) {
        return name.starts_with("Photo") &&
               (name.find("Check") != std::string::npos ||
                name.find("Create") != std::string::npos ||
                name.find("Submit") != std::string::npos);
    }

    void* Master(const char* getter) {
        auto method = Il2cppUtils::GetMethod("Assembly-CSharp.dll", "Solis.Common.Master", "MasterManager", getter);
        if (!method) return nullptr;
        return reinterpret_cast<void* (*)(void*)>(method->function)(method->address);
    }

    void* Find(const char* getter, const std::string& id) {
        if (id.empty()) return nullptr;
        auto master = Master(getter);
        auto method = MethodOf(master, "FindByKey", 1);
        if (!method) return nullptr;
        return reinterpret_cast<void* (*)(void*, String*, const Method*)>(method->methodPointer)(
            master, String::New(id), method);
    }

    bool MotionExists(const std::string& pose, const std::string& character) {
        auto master = Master("get_PhotoPoseMotionMaster");
        static auto resolved = Il2cppUtils::GetMethod("Assembly-CSharp.dll", "Solis.Common.Master",
            "PhotoPoseMotionMaster", "FindByKey", {"System.String", "System.String"});
        auto method = resolved ? static_cast<Method*>(resolved->address) : nullptr;
        if (!master || !method) return false;
        return reinterpret_cast<void* (*)(void*, String*, String*, const Method*)>(method->methodPointer)(
            master, String::New(pose), String::New(character), method) != nullptr;
    }

    bool ReadInventory(void* source, Inventory& target, bool initial) {
        auto characters = Field(source, "characters_");
        auto costumes = Field(source, "costumes_");
        auto hairs = Field(source, "hairs_");
        auto poses = Field(source, "photoPoses_");
        if (!characters || !costumes || !hairs || !poses) return false;
        if (initial) target = {};
        for (auto actor : Items(characters)) {
            auto id = Text(actor, "get_CharacterId");
            if (!id.empty()) target.actors[id] = {Text(actor, "get_LiveCostumeId"), Text(actor, "get_LiveHairId"),
                                                Text(actor, "get_FavoriteCostumeId"), Text(actor, "get_FavoriteHairId")};
        }
        for (auto item : Items(costumes)) target.costumes.insert(Text(item, "get_CostumeId"));
        for (auto item : Items(hairs)) target.hairs.insert(Text(item, "get_HairId"));
        for (auto item : Items(poses)) target.poses.insert(Text(item, "get_PhotoPoseId"));
        target.costumes.erase(""); target.hairs.erase(""); target.poses.erase("");
        target.ready = !target.actors.empty() && !target.costumes.empty() && !target.hairs.empty();
        return true;
    }

    bool CostumeAllowed(void* costume, void* specifier, const std::string& character) {
        if (!costume || Text(costume, "get_CharacterId") != character ||
            Field<bool>(costume, "isDisableAdmin_") || Field<bool>(costume, "isUserUnavailable_")) return false;
        if (!specifier) return true;
        // Use the unhooked game predicate. ForceCostumeTypeId is not an additional AND
        // constraint in IsAppropriateCostume (verified against the 6.1.1 ARM64 code).
        return validateCostume && validateCostume(specifier, costume, nullptr);
    }

    bool HairAllowed(void* hair, const std::string& character, const std::string& costume) {
        if (!hair || Text(hair, "get_CharacterId") != character || Field<bool>(hair, "isDisableAdmin_")) return false;
        auto costumeMaster = Find("get_CostumeMaster", costume);
        return costumeMaster && validateHair && validateHair(hair, costumeMaster, nullptr);
    }

    std::set<int> CollectExpressionPoseTypes(void* specifier) {
        std::set<int> types;
        if (!specifier || !MethodOf(specifier, "GetStagePositionList")) return types;
        for (auto position : Items(Get(specifier, "GetStagePositionList"))) {
            const int poseType = Get<int>(position, "get_PossiblePhotoPoseType");
            if (poseType != 0) types.insert(poseType);
        }
        return types;
    }

    bool OutfitSupportsPoseTypes(void* costumeMaster, void* hairMaster, const std::set<int>& requiredPoseTypes) {
        if (requiredPoseTypes.empty()) return true;
        for (auto master : {costumeMaster, hairMaster}) {
            if (!master) continue;
            const auto blocked = Items<int>(Field(master, "impossiblePhotoPoseTypes_"));
            for (const int required : requiredPoseTypes) {
                if (required != 0 && std::find(blocked.begin(), blocked.end(), required) != blocked.end()) {
                    return false;
                }
            }
        }
        return true;
    }

    bool ResolveExpressionStagePoseType(void* expression, int number, int& outPoseType) {
        if (!expression) return false;
        auto positions = Master("get_PhotoExpressionStagePositionMaster");
        static auto resolved = Il2cppUtils::GetMethod("Assembly-CSharp.dll", "Solis.Common.Master",
            "PhotoExpressionStagePositionMaster", "FindByKey", {"System.String", "System.Int32"});
        auto findPosition = resolved ? static_cast<Method*>(resolved->address) : nullptr;
        if (!positions || !findPosition) return false;
        auto position = reinterpret_cast<void* (*)(void*, String*, int, const Method*)>(findPosition->methodPointer)(
            positions, String::New(Text(expression, "get_StageId")), number, findPosition);
        if (!position) return false;
        outPoseType = Get<int>(position, "get_PossiblePhotoPoseType");
        return true;
    }

    std::string FindOwnedCompatiblePose(const Inventory& owned, void* expression, const std::string& requested,
                                        const std::string& characterId, const std::string& costumeId,
                                        const std::string& hairId, int allowedType) {
        return SelectOwnedId(owned.poses, requested, [&](const auto& id) {
            if (expression && Contains(Field(expression, "impossiblePhotoPoseIds_"), id)) return false;
            auto pose = Find("get_PhotoPoseMaster", id);
            if (!pose || !MotionExists(id, characterId)) return false;
            const int type = Get<int>(pose, "get_PoseType");
            if (allowedType && type != allowedType) return false;
            for (auto master : {Find("get_CostumeMaster", costumeId), Find("get_HairMaster", hairId)}) {
                auto types = Items<int>(Field(master, "impossiblePhotoPoseTypes_"));
                if (std::find(types.begin(), types.end(), type) != types.end()) return false;
            }
            return true;
        });
    }

    bool OutfitHasOwnedPosesForTypes(const Inventory& owned, void* expression, const std::string& characterId,
                                     const std::string& costumeId, const std::string& hairId,
                                     const std::set<int>& requiredPoseTypes) {
        for (const int poseType : requiredPoseTypes) {
            if (FindOwnedCompatiblePose(owned, expression, "", characterId, costumeId, hairId, poseType).empty()) {
                return false;
            }
        }
        return true;
    }

    bool FindOwnedOutfitPair(const Inventory& owned, const std::string& characterId,
                             const std::string& preferredCostumeId, const std::string& preferredHairId,
                             void* specifier, std::string& outCostume, std::string& outHair,
                             const SceneRules* specialRules = nullptr,
                             const std::set<int>& preferredPoseTypes = {},
                             bool requirePoseTypes = false,
                             void* expressionForPoseCheck = nullptr) {
        const auto actorIt = owned.actors.find(characterId);
        if (actorIt == owned.actors.end()) return false;
        const auto& equipped = actorIt->second;

        std::vector<std::string> costumeOrder;
        const auto pushCostume = [&](const std::string& id) {
            if (!id.empty() && owned.costumes.contains(id) &&
                std::find(costumeOrder.begin(), costumeOrder.end(), id) == costumeOrder.end()) {
                costumeOrder.push_back(id);
            }
        };
        pushCostume(preferredCostumeId);
        pushCostume(equipped.liveCostume);
        pushCostume(equipped.favoriteCostume);
        for (const auto& id : owned.costumes) pushCostume(id);

        std::vector<std::string> hairOrder;
        const auto pushHair = [&](const std::string& id) {
            if (!id.empty() && owned.hairs.contains(id) &&
                std::find(hairOrder.begin(), hairOrder.end(), id) == hairOrder.end()) {
                hairOrder.push_back(id);
            }
        };
        pushHair(preferredHairId);
        pushHair(equipped.liveHair);
        pushHair(equipped.favoriteHair);
        for (const auto& id : owned.hairs) pushHair(id);

        const auto search = [&](bool checkPoses) -> bool {
            for (const auto& costumeId : costumeOrder) {
                auto costumeMaster = Find("get_CostumeMaster", costumeId);
                if (!CostumeAllowed(costumeMaster, specifier, characterId)) continue;
                if (specialRules && specialRules->hasCostumeRules &&
                    !ContainsStr(specialRules->costumeTypes, Text(costumeMaster, "get_CostumeTypeId"))) {
                    continue;
                }
                for (const auto& hairId : hairOrder) {
                    auto hairMaster = Find("get_HairMaster", hairId);
                    if (!HairAllowed(hairMaster, characterId, costumeId)) continue;
                    if (checkPoses) {
                        if (!OutfitSupportsPoseTypes(costumeMaster, hairMaster, preferredPoseTypes)) continue;
                        if (expressionForPoseCheck &&
                            !OutfitHasOwnedPosesForTypes(owned, expressionForPoseCheck, characterId,
                                                         costumeId, hairId, preferredPoseTypes)) {
                            continue;
                        }
                    }
                    outCostume = costumeId;
                    outHair = hairId;
                    return true;
                }
            }
            return false;
        };

        if (!preferredPoseTypes.empty()) {
            if (search(true)) return true;
            if (requirePoseTypes) return false;
        }
        return search(false);
    }

    void* BuildForceActorCostume(const std::string& characterId, void* costumeSpecifier) {
        if (characterId.empty() || !costumeSpecifier) return nullptr;
        auto forcedType = Text(costumeSpecifier, "get_ForceCostumeTypeId");
        if (forcedType.empty()) forcedType = Text(Get(costumeSpecifier, "get_ForceCostumeType"), "get_Id");
        if (forcedType.empty()) return nullptr;
        static auto force = Il2cppUtils::GetMethod("Assembly-CSharp.dll", "Solis.Common.Data",
            "CostumeSpecifierExtensions", "GetForceCostume");
        static auto actorClass = Il2cppUtils::GetClass("Assembly-CSharp.dll", "Solis.Common.Data", "ActorCostume");
        auto character = Find("get_CharacterMaster", characterId);
        if (!force || !actorClass || !character) return nullptr;
        auto costume = reinterpret_cast<void* (*)(void*, void*, void*)>(force->function)(
            costumeSpecifier, character, force->address);
        if (!costume) return nullptr;
        auto actor = actorClass->New<void*>();
        auto ctor = MethodOf(actor, ".ctor", 2);
        if (!actor || !ctor) return nullptr;
        reinterpret_cast<void (*)(void*, void*, void*, const Method*)>(ctor->methodPointer)(
            actor, costume, nullptr, ctor);
        return Text(actor, "get_CostumeId").empty() ? nullptr : actor;
    }

    SceneRules ReadSpecialActivityRules(void* specifier, const std::string& id) {
        SceneRules scene;
        scene.kind = "SpecialPhotoActivity";
        scene.id = id;
        scene.hasCostumeRules = MethodOf(specifier, "get_CostumeTypes") != nullptr;
        scene.forcedCostumeType = Text(specifier, "get_ForceCostumeTypeId");
        if (scene.forcedCostumeType.empty()) scene.forcedCostumeType = Text(Get(specifier, "get_ForceCostumeType"), "get_Id");
        for (auto type : Items(Get(specifier, "get_CostumeTypes"))) scene.costumeTypes.push_back(Text(type, "get_Id"));
        scene.forbiddenCharacters = Strings(Get(specifier, "get_ImpossibleShootingCharacterIds"));
        scene.allowedCharacters = Strings(Get(specifier, "get_CharacterIds"));
        scene.action = MethodOf(specifier, "get_ActionType") ? Get<int>(specifier, "get_ActionType") : Get<int>(specifier, "get_Type");
        return scene;
    }

    std::string RequestFingerprint(void* request) {
        std::string result;
        for (const auto field : {"characterId_", "costumeId_", "hairId_", "photoExpressionId_", "startCharacterId_"}) {
            auto value = Field<String*>(request, field);
            result += value ? value->ToString() : "";
            result += '\n';
        }
        for (const auto field : {"characterIds_", "costumeIds_", "hairIds_", "selectedCharacterIds_",
                                 "selectedCostumeIds_", "selectedHairIds_"}) {
            for (const auto& value : Strings(Field(request, field))) result += value + '\n';
            result += '|';
        }
        for (auto param : Items(Field(request, "createExpressionShootingParams_"))) {
            result += Text(param, "get_MainCharacterId") + '\n' + Text(param, "get_PhotoPoseId") + '\n';
            for (const auto field : {"characterIds_", "photoPoseIds_"})
                for (const auto& value : Strings(Field(param, field))) result += value + '\n';
        }
        return result;
    }

    std::string ActivityIdentity(void* request) {
        std::string result;
        for (const auto getter : {"get_ActivityFanEventId", "get_ActivityPromotionId", "get_ActivityRefreshId"})
            result += '\n' + Text(request, getter);
        result += '\n' + std::to_string(Get<int>(request, "get_ActivityRefreshLevel"));
        for (const auto getter : {"get_CharacterIds", "get_ItemIds"}) {
            result += '|'; for (const auto& id : Strings(Get(request, getter))) result += '\n' + id;
        }
        return result;
    }

    void* ResolveRequestCostumeSpecifier(void* request, const std::string& name) {
        if (name == "PhotoCheckExpressionShootingRequest" || name == "PhotoCreateExpressionShootingsRequest") {
            return Find("get_PhotoExpressionMaster", Text(request, "get_PhotoExpressionId"));
        }
        const int action = MethodOf(request, "get_ActionType") ? Get<int>(request, "get_ActionType") : 0;
        if (action == 1 || action == 2) {
            if (name.starts_with("PhotoContest")) {
                return Find("get_PhotoContestActivityMaster", Text(request, "get_PhotoContestActivityId"));
            }
            if (name.find("Special") == std::string::npos) {
                return Find("get_PhotoActivityMaster", Text(request, "get_PhotoActivityId"));
            }
        }
        return nullptr;
    }

    bool ResolveRequestRules(void* request, const std::string& name,
                             void*& outSpecifier, SceneRules& outSpecialRules, bool& outHasSpecialRules) {
        outSpecifier = nullptr;
        outHasSpecialRules = false;
        const bool isExpression = name == "PhotoCheckExpressionShootingRequest" ||
                                  name == "PhotoCreateExpressionShootingsRequest";
        const int action = MethodOf(request, "get_ActionType") ? Get<int>(request, "get_ActionType") : 0;
        const bool isSpecialActivity = name.find("Special") != std::string::npos && (action == 1 || action == 2);
        if (isSpecialActivity) {
            std::lock_guard lock(specialSceneMutex);
            const auto it = specialScenes.find(SceneKey("SpecialPhotoActivity", std::to_string(action)));
            if (it == specialScenes.end()) return false;
            outSpecialRules = it->second;
            outHasSpecialRules = true;
            return true;
        }
        outSpecifier = ResolveRequestCostumeSpecifier(request, name);
        return !(isExpression || action == 1 || action == 2) || outSpecifier != nullptr;
    }

    bool IsActorOutfitValid(const Inventory& owned, const std::string& characterId,
                            const std::string& costumeId, const std::string& hairId,
                            void* specifier, const SceneRules* specialRules) {
        if (characterId.empty() || costumeId.empty() || hairId.empty()) return false;
        if (!owned.actors.contains(characterId)) return false;
        if (specialRules) {
            if (ContainsStr(specialRules->forbiddenCharacters, characterId)) return false;
            if (!specialRules->allowedCharacters.empty() && !ContainsStr(specialRules->allowedCharacters, characterId)) {
                return false;
            }
        }
        if (owned.costumes.contains(costumeId) && owned.hairs.contains(hairId)) {
            auto costumeMaster = Find("get_CostumeMaster", costumeId);
            auto hairMaster = Find("get_HairMaster", hairId);
            bool costumeOk = CostumeAllowed(costumeMaster, specifier, characterId);
            if (costumeOk && specialRules && specialRules->hasCostumeRules) {
                costumeOk = ContainsStr(specialRules->costumeTypes, Text(costumeMaster, "get_CostumeTypeId"));
            }
            if (costumeOk && HairAllowed(hairMaster, characterId, costumeId)) {
                return true;
            }
        }
        if (specifier) {
            if (auto forceActor = BuildForceActorCostume(characterId, specifier)) {
                if (Text(forceActor, "get_CostumeId") == costumeId) {
                    if (Text(forceActor, "get_HairId") == hairId ||
                        (owned.hairs.contains(hairId) &&
                         HairAllowed(Find("get_HairMaster", hairId), characterId, costumeId))) {
                        return true;
                    }
                }
            }
        }
        if (specialRules && !specialRules->forcedCostumeType.empty()) {
            auto costumeMaster = Find("get_CostumeMaster", costumeId);
            if (costumeMaster && Text(costumeMaster, "get_CharacterId") == characterId &&
                !Field<bool>(costumeMaster, "isDisableAdmin_") &&
                !Field<bool>(costumeMaster, "isUserUnavailable_") &&
                Text(costumeMaster, "get_CostumeTypeId") == specialRules->forcedCostumeType) {
                if (Text(costumeMaster, "get_DefaultHairId") == hairId ||
                    (owned.hairs.contains(hairId) &&
                     HairAllowed(Find("get_HairMaster", hairId), characterId, costumeId))) {
                    return true;
                }
            }
        }
        return false;
    }

    bool ArePhotoRequestActorsOwnedValid(void* request, const std::string& name, const Inventory& owned) {
        const bool isExpression = name == "PhotoCheckExpressionShootingRequest" ||
                                  name == "PhotoCreateExpressionShootingsRequest";
        void* specifier = nullptr;
        SceneRules specialRules;
        bool hasSpecialRules = false;
        if (!ResolveRequestRules(request, name, specifier, specialRules, hasSpecialRules)) return false;
        const SceneRules* specialPtr = hasSpecialRules ? &specialRules : nullptr;

        bool checkedAny = false;
        const auto checkRoster = [&](const char* cGetter, const char* cosGetter, const char* hGetter) -> bool {
            if (!MethodOf(request, cGetter)) return true;
            auto chars = Strings(Get(request, cGetter));
            auto costumes = Strings(Get(request, cosGetter));
            auto hairs = Strings(Get(request, hGetter));
            if (chars.empty() && costumes.empty() && hairs.empty()) return true;
            if (!Aligned(chars, costumes, hairs)) return false;
            checkedAny = true;
            for (size_t i = 0; i < chars.size(); ++i) {
                if (!IsActorOutfitValid(owned, chars[i], costumes[i], hairs[i], specifier, specialPtr)) return false;
            }
            return true;
        };

        if (!checkRoster("get_CharacterIds", "get_CostumeIds", "get_HairIds")) return false;
        if (!checkRoster("get_SelectedCharacterIds", "get_SelectedCostumeIds", "get_SelectedHairIds")) return false;
        if (isExpression && !Text(request, "get_CharacterId").empty()) {
            checkedAny = true;
            if (!IsActorOutfitValid(owned, Text(request, "get_CharacterId"), Text(request, "get_CostumeId"),
                                    Text(request, "get_HairId"), specifier, specialPtr)) return false;
        }
        return checkedAny;
    }

    PreparedRequest CloneRequest(void* request) {
        auto clone = Get(request, "Clone");
        if (!clone) return PreparedRequest(request);
        const auto handle = UnityResolve::Invoke<uint32_t>("il2cpp_gchandle_new", clone, false);
        if (!handle) return PreparedRequest(request);
        return PreparedRequest(clone, handle);
    }

    PreparedRequest PrepareCostumeRequest(void* request, const std::string& name, const Inventory& owned) {
        if (name == "CostumeSetRequest" || name == "CostumeLiveSetRequest") {
            const auto reqCostume = Text(request, "get_CostumeId");
            const auto reqHair = Text(request, "get_HairId");
            auto costumeMaster = Find("get_CostumeMaster", reqCostume);
            auto hairMaster = Find("get_HairMaster", reqHair);
            const auto costumeCharId = costumeMaster ? Text(costumeMaster, "get_CharacterId") : "";
            const auto hairCharId = hairMaster ? Text(hairMaster, "get_CharacterId") : "";
            std::string roomCharId;
            {
                std::lock_guard lock(costumeRoomMutex);
                roomCharId = activeCostumeRoomCharacterId;
            }
            std::string characterId;
            if (!costumeCharId.empty() && costumeCharId == hairCharId && owned.actors.contains(costumeCharId)) {
                characterId = costumeCharId;
            } else if (!roomCharId.empty() && owned.actors.contains(roomCharId)) {
                characterId = roomCharId;
            } else if (!hairCharId.empty() && owned.actors.contains(hairCharId)) {
                characterId = hairCharId;
            } else if (!costumeCharId.empty() && owned.actors.contains(costumeCharId)) {
                characterId = costumeCharId;
            } else if (!owned.actors.empty()) {
                characterId = owned.actors.begin()->first;
            }
            std::string chosenCostume, chosenHair;
            if (!FindOwnedOutfitPair(owned, characterId, reqCostume, reqHair, nullptr, chosenCostume, chosenHair)) {
                Log::ErrorFmt("PhotoRequests: %s unchanged, no owned outfit for %s", name.c_str(), characterId.c_str());
                return PreparedRequest(request);
            }
            if (chosenCostume == reqCostume && chosenHair == reqHair) {
                if (Config::dbgMode) {
                    Log::InfoFmt("PhotoRequests: %s forwarded original (costume already owned)", name.c_str());
                }
                return PreparedRequest(request);
            }
            const auto originalFingerprint = RequestFingerprint(request);
            auto candidate = CloneRequest(request);
            auto clone = candidate.get();
            if (clone == request) return PreparedRequest(request);
            if (!SetText(clone, "set_CostumeId", chosenCostume) || !SetText(clone, "set_HairId", chosenHair) ||
                RequestFingerprint(request) != originalFingerprint) {
                Log::ErrorFmt("PhotoRequests: %s failed to write owned outfit on clone", name.c_str());
                return PreparedRequest(request);
            }
            if (Config::dbgMode) {
                Log::InfoFmt("PhotoRequests: %s prepared fast on clone (%s,%s) -> (%s,%s)",
                             name.c_str(), reqCostume.c_str(), reqHair.c_str(),
                             chosenCostume.c_str(), chosenHair.c_str());
            }
            return candidate;
        }
        if (name == "CostumeCheckBulkRequest") {
            const auto origCostumes = Strings(Get(request, "get_CostumeIds"));
            const auto origHairs = Strings(Get(request, "get_HairIds"));
            std::vector<std::string> filteredCostumes, filteredHairs;
            std::set<std::string> seenCostumes, seenHairs;
            for (const auto& id : origCostumes) {
                if (!owned.costumes.contains(id) || !seenCostumes.insert(id).second) continue;
                auto master = Find("get_CostumeMaster", id);
                if (CostumeAllowed(master, nullptr, Text(master, "get_CharacterId"))) {
                    filteredCostumes.push_back(id);
                }
            }
            for (const auto& id : origHairs) {
                if (!owned.hairs.contains(id) || !seenHairs.insert(id).second) continue;
                auto master = Find("get_HairMaster", id);
                if (master && !Field<bool>(master, "isDisableAdmin_")) {
                    filteredHairs.push_back(id);
                }
            }
            if (filteredCostumes == origCostumes && filteredHairs == origHairs) {
                if (Config::dbgMode) {
                    Log::InfoFmt("PhotoRequests: %s forwarded original (bulk ids already owned)", name.c_str());
                }
                return PreparedRequest(request);
            }
            if (filteredCostumes.empty() && filteredHairs.empty() && !owned.costumes.empty()) {
                for (const auto& id : owned.costumes) {
                    auto master = Find("get_CostumeMaster", id);
                    if (CostumeAllowed(master, nullptr, Text(master, "get_CharacterId"))) {
                        filteredCostumes.push_back(id);
                        break;
                    }
                }
            }
            const auto originalFingerprint = RequestFingerprint(request);
            auto candidate = CloneRequest(request);
            auto clone = candidate.get();
            if (clone == request) return PreparedRequest(request);
            if (!Replace(Get(clone, "get_CostumeIds"), filteredCostumes) ||
                !Replace(Get(clone, "get_HairIds"), filteredHairs) ||
                RequestFingerprint(request) != originalFingerprint) {
                Log::ErrorFmt("PhotoRequests: %s failed to write owned bulk ids on clone", name.c_str());
                return PreparedRequest(request);
            }
            if (Config::dbgMode) {
                Log::InfoFmt("PhotoRequests: %s prepared fast on clone costumes=%zu->%zu hairs=%zu->%zu",
                             name.c_str(), origCostumes.size(), filteredCostumes.size(),
                             origHairs.size(), filteredHairs.size());
            }
            return candidate;
        }
        return PreparedRequest(request);
    }

    PreparedRequest PrepareExpressionPoseRequest(void* request, const Inventory& owned,
                                                 void* overrideExpression = nullptr,
                                                 const std::string& overrideExpressionId = "",
                                                 const std::vector<std::pair<int, int>>* overrideStagePositions = nullptr) {
        const auto origExpressionId = Text(request, "get_PhotoExpressionId");
        auto origExpression = Find("get_PhotoExpressionMaster", origExpressionId);
        auto expression = overrideExpression ? overrideExpression : origExpression;
        if (!expression) {
            Log::Error("PhotoRequests: PhotoCreateExpressionShootingsRequest unchanged, expression master missing");
            return PreparedRequest(request);
        }
        const bool expressionChanged = overrideExpression != nullptr &&
                                       !overrideExpressionId.empty() &&
                                       overrideExpressionId != origExpressionId;

        auto parameters = Items(Get(request, "get_CreateExpressionShootingParams"));
        std::vector<int> paramPoseTypes;
        std::vector<int> mappedPositionNumbers;
        bool positionsChanged = false;
        paramPoseTypes.reserve(parameters.size());
        mappedPositionNumbers.reserve(parameters.size());
        std::map<std::string, std::set<int>> requiredTypesByActor;
        for (auto param : parameters) {
            const int origPosNum = Get<int>(param, "get_StagePositionNumber");
            int targetPosNum = origPosNum;
            int allowedType = 0;
            if (expressionChanged && overrideStagePositions && !overrideStagePositions->empty()) {
                int origPoseType = 0;
                if (origExpression) {
                    ResolveExpressionStagePoseType(origExpression, origPosNum, origPoseType);
                }
                const std::pair<int, int>* chosenPos = nullptr;
                for (const auto& pos : *overrideStagePositions) {
                    if (pos.first == origPosNum && (origPoseType == 0 || pos.second == origPoseType)) {
                        chosenPos = &pos;
                        break;
                    }
                }
                if (!chosenPos && origPoseType != 0) {
                    for (const auto& pos : *overrideStagePositions) {
                        if (pos.second == origPoseType) {
                            chosenPos = &pos;
                            break;
                        }
                    }
                }
                if (!chosenPos) {
                    chosenPos = &overrideStagePositions->front();
                }
                targetPosNum = chosenPos->first;
                allowedType = chosenPos->second;
                if (targetPosNum != origPosNum) positionsChanged = true;
            } else if (!ResolveExpressionStagePoseType(expression, origPosNum, allowedType)) {
                Log::Error("PhotoRequests: PhotoCreateExpressionShootingsRequest unchanged, unknown stage position");
                return PreparedRequest(request);
            }
            paramPoseTypes.push_back(allowedType);
            mappedPositionNumbers.push_back(targetPosNum);
            for (const auto& cid : Strings(Get(param, "get_CharacterIds"))) {
                if (!cid.empty()) requiredTypesByActor[cid].insert(allowedType);
            }
            const auto mainCid = Text(param, "get_MainCharacterId");
            if (!mainCid.empty()) requiredTypesByActor[mainCid].insert(allowedType);
        }

        std::map<std::string, ActorSelection> actors;
        bool actorsChanged = false;
        const auto resolveActor = [&](const std::string& cid, const std::string& reqCostume,
                                      const std::string& reqHair, ActorSelection& out) -> bool {
            if (const auto it = actors.find(cid); it != actors.end()) {
                out = it->second;
                if (out.costume != reqCostume || out.hair != reqHair) actorsChanged = true;
                return true;
            }
            const auto reqTypesIt = requiredTypesByActor.find(cid);
            const std::set<int> emptyTypes;
            const auto& reqTypes = reqTypesIt != requiredTypesByActor.end() ? reqTypesIt->second : emptyTypes;

            if (IsActorOutfitValid(owned, cid, reqCostume, reqHair, expression, nullptr) &&
                OutfitHasOwnedPosesForTypes(owned, expression, cid, reqCostume, reqHair, reqTypes)) {
                out = {cid, reqCostume, reqHair};
                actors[cid] = out;
                return true;
            }

            std::string chosenCostume, chosenHair;
            if (FindOwnedOutfitPair(owned, cid, reqCostume, reqHair, expression, chosenCostume, chosenHair,
                                    nullptr, reqTypes, /*requirePoseTypes=*/true, expression)) {
                out = {cid, chosenCostume, chosenHair};
                actors[cid] = out;
                if (chosenCostume != reqCostume || chosenHair != reqHair) actorsChanged = true;
                return true;
            }
            if (auto forceActor = BuildForceActorCostume(cid, expression)) {
                const auto forceCostume = Text(forceActor, "get_CostumeId");
                const auto forceHair = Text(forceActor, "get_HairId");
                if (!forceCostume.empty() && !forceHair.empty() &&
                    OutfitHasOwnedPosesForTypes(owned, expression, cid, forceCostume, forceHair, reqTypes)) {
                    out = {cid, forceCostume, forceHair};
                    actors[cid] = out;
                    if (forceCostume != reqCostume || forceHair != reqHair) actorsChanged = true;
                    return true;
                }
            }
            return false;
        };

        struct PlannedRoster {
            const char* cosGetter;
            const char* hairGetter;
            std::vector<std::string> costumes;
            std::vector<std::string> hairs;
        };
        std::vector<PlannedRoster> plannedRosters;
        const auto planRoster = [&](const char* cGetter, const char* cosGetter, const char* hGetter) -> bool {
            if (!MethodOf(request, cGetter)) return true;
            const auto chars = Strings(Get(request, cGetter));
            const auto costumes = Strings(Get(request, cosGetter));
            const auto hairs = Strings(Get(request, hGetter));
            if (chars.empty() && costumes.empty() && hairs.empty()) return true;
            if (!Aligned(chars, costumes, hairs)) return false;
            PlannedRoster roster{cosGetter, hGetter, costumes, hairs};
            for (size_t i = 0; i < chars.size(); ++i) {
                ActorSelection selected;
                if (!resolveActor(chars[i], costumes[i], hairs[i], selected)) return false;
                roster.costumes[i] = selected.costume;
                roster.hairs[i] = selected.hair;
            }
            plannedRosters.push_back(std::move(roster));
            return true;
        };

        if (!planRoster("get_CharacterIds", "get_CostumeIds", "get_HairIds") ||
            !planRoster("get_SelectedCharacterIds", "get_SelectedCostumeIds", "get_SelectedHairIds")) {
            Log::Error("PhotoRequests: PhotoCreateExpressionShootingsRequest unchanged, no pose-compatible outfit");
            return PreparedRequest(request);
        }
        bool hasSingleActor = false;
        ActorSelection singleActor;
        if (!Text(request, "get_CharacterId").empty()) {
            hasSingleActor = true;
            if (!resolveActor(Text(request, "get_CharacterId"), Text(request, "get_CostumeId"),
                              Text(request, "get_HairId"), singleActor)) {
                Log::Error("PhotoRequests: PhotoCreateExpressionShootingsRequest unchanged, no pose-compatible single outfit");
                return PreparedRequest(request);
            }
        }
        if (actors.empty()) {
            Log::Error("PhotoRequests: PhotoCreateExpressionShootingsRequest unchanged, empty actor roster");
            return PreparedRequest(request);
        }

        struct PlannedPoseParam {
            std::vector<std::string> poses;
            bool hasMain{};
            std::string mainPose;
        };
        std::vector<PlannedPoseParam> plannedPoses;
        plannedPoses.reserve(parameters.size());
        bool posesChanged = false;

        for (size_t idx = 0; idx < parameters.size(); ++idx) {
            auto param = parameters[idx];
            const int allowedType = paramPoseTypes[idx];
            const auto ids = Strings(Get(param, "get_CharacterIds"));
            const auto poses = Strings(Get(param, "get_PhotoPoseIds"));
            if (ids.size() != poses.size()) {
                Log::Error("PhotoRequests: PhotoCreateExpressionShootingsRequest unchanged, pose list mismatch");
                return PreparedRequest(request);
            }
            PlannedPoseParam entry;
            entry.poses.reserve(poses.size());
            for (size_t i = 0; i < ids.size(); ++i) {
                const auto it = actors.find(ids[i]);
                if (it == actors.end()) {
                    Log::Error("PhotoRequests: PhotoCreateExpressionShootingsRequest unchanged, unknown actor in param");
                    return PreparedRequest(request);
                }
                const auto resolvedPose = FindOwnedCompatiblePose(
                    owned, expression, poses[i], it->second.character, it->second.costume, it->second.hair, allowedType);
                if (resolvedPose.empty()) {
                    Log::ErrorFmt("PhotoRequests: PhotoCreateExpressionShootingsRequest unchanged, no owned pose for %s type=%d",
                                  ids[i].c_str(), allowedType);
                    return PreparedRequest(request);
                }
                if (resolvedPose != poses[i]) posesChanged = true;
                entry.poses.push_back(resolvedPose);
            }
            const auto main = Text(param, "get_MainCharacterId");
            if (!main.empty()) {
                const auto it = actors.find(main);
                if (it == actors.end()) return PreparedRequest(request);
                const auto reqMainPose = Text(param, "get_PhotoPoseId");
                const auto resolvedMainPose = FindOwnedCompatiblePose(
                    owned, expression, reqMainPose, it->second.character, it->second.costume, it->second.hair, allowedType);
                if (resolvedMainPose.empty()) return PreparedRequest(request);
                if (resolvedMainPose != reqMainPose) posesChanged = true;
                entry.hasMain = true;
                entry.mainPose = resolvedMainPose;
            }
            plannedPoses.push_back(std::move(entry));
        }

        if (!expressionChanged && !positionsChanged && !actorsChanged && !posesChanged) {
            if (Config::dbgMode) {
                Log::Info("PhotoRequests: PhotoCreateExpressionShootingsRequest forwarded original (expression outfits & poses valid)");
            }
            return PreparedRequest(request);
        }

        const auto originalFingerprint = RequestFingerprint(request);
        auto candidate = CloneRequest(request);
        auto clone = candidate.get();
        if (clone == request) return PreparedRequest(request);

        if (expressionChanged && !SetText(clone, "set_PhotoExpressionId", overrideExpressionId)) {
            Log::Error("PhotoRequests: PhotoCreateExpressionShootingsRequest failed to write fallback expression id on clone");
            return PreparedRequest(request);
        }
        if (actorsChanged) {
            for (const auto& roster : plannedRosters) {
                if (!Replace(Get(clone, roster.cosGetter), roster.costumes) ||
                    !Replace(Get(clone, roster.hairGetter), roster.hairs)) {
                    Log::Error("PhotoRequests: PhotoCreateExpressionShootingsRequest failed to write outfits on clone");
                    return PreparedRequest(request);
                }
            }
            if (hasSingleActor &&
                (!SetText(clone, "set_CostumeId", singleActor.costume) ||
                 !SetText(clone, "set_HairId", singleActor.hair))) {
                Log::Error("PhotoRequests: PhotoCreateExpressionShootingsRequest failed to write single outfit on clone");
                return PreparedRequest(request);
            }
        }
        if (posesChanged || positionsChanged) {
            auto cloneParams = Items(Get(clone, "get_CreateExpressionShootingParams"));
            if (cloneParams.size() != plannedPoses.size() || cloneParams.size() != mappedPositionNumbers.size()) {
                return PreparedRequest(request);
            }
            for (size_t i = 0; i < cloneParams.size(); ++i) {
                if (positionsChanged &&
                    !Set<int>(cloneParams[i], "set_StagePositionNumber", mappedPositionNumbers[i])) {
                    return PreparedRequest(request);
                }
                if (posesChanged) {
                    if (!Replace(Get(cloneParams[i], "get_PhotoPoseIds"), plannedPoses[i].poses)) return PreparedRequest(request);
                    if (plannedPoses[i].hasMain && !SetText(cloneParams[i], "set_PhotoPoseId", plannedPoses[i].mainPose)) {
                        return PreparedRequest(request);
                    }
                }
            }
        }
        if (RequestFingerprint(request) != originalFingerprint) {
            Log::Error("PhotoRequests: PhotoCreateExpressionShootingsRequest clone integrity check failed");
            return PreparedRequest(request);
        }
        if (Config::dbgMode) {
            Log::InfoFmt("PhotoRequests: PhotoCreateExpressionShootingsRequest prepared fast on clone expr=%s->%s actorsChanged=%d posesChanged=%d posChanged=%d params=%zu bytes=%d",
                         origExpressionId.c_str(), expressionChanged ? overrideExpressionId.c_str() : origExpressionId.c_str(),
                         actorsChanged ? 1 : 0, posesChanged ? 1 : 0, positionsChanged ? 1 : 0,
                         plannedPoses.size(), Get<int>(clone, "CalculateSize"));
        }
        return candidate;
    }

    PreparedRequest PreparePhotoActorsFallback(void* request, const std::string& name, const Inventory& owned) {
        const bool isExpression = name == "PhotoCheckExpressionShootingRequest";
        void* specifier = nullptr;
        SceneRules specialRules;
        bool hasSpecialRules = false;
        if (!ResolveRequestRules(request, name, specifier, specialRules, hasSpecialRules)) {
            Log::ErrorFmt("PhotoRequests: %s unchanged, scene rules unavailable", name.c_str());
            return PreparedRequest(request);
        }
        const SceneRules* specialPtr = hasSpecialRules ? &specialRules : nullptr;
        const auto preferredPoseTypes = isExpression ? CollectExpressionPoseTypes(specifier) : std::set<int>{};

        bool changed = false;
        const auto resolveActor = [&](const std::string& cid, const std::string& reqCostume,
                                      const std::string& reqHair, std::string& outCostume, std::string& outHair) -> bool {
            if (IsActorOutfitValid(owned, cid, reqCostume, reqHair, specifier, specialPtr)) {
                outCostume = reqCostume;
                outHair = reqHair;
                return true;
            }
            if (FindOwnedOutfitPair(owned, cid, reqCostume, reqHair, specifier, outCostume, outHair,
                                    specialPtr, preferredPoseTypes, /*requirePoseTypes=*/false)) {
                changed = true;
                return true;
            }
            if (specifier) {
                if (auto forceActor = BuildForceActorCostume(cid, specifier)) {
                    outCostume = Text(forceActor, "get_CostumeId");
                    outHair = Text(forceActor, "get_HairId");
                    if (!outCostume.empty() && !outHair.empty()) {
                        changed = true;
                        return true;
                    }
                }
            }
            return false;
        };

        struct PlannedRoster {
            const char* cosGetter;
            const char* hairGetter;
            std::vector<std::string> costumes;
            std::vector<std::string> hairs;
        };
        std::vector<PlannedRoster> plannedRosters;
        const auto planRoster = [&](const char* cGetter, const char* cosGetter, const char* hGetter) -> bool {
            if (!MethodOf(request, cGetter)) return true;
            const auto chars = Strings(Get(request, cGetter));
            const auto costumes = Strings(Get(request, cosGetter));
            const auto hairs = Strings(Get(request, hGetter));
            if (chars.empty() && costumes.empty() && hairs.empty()) return true;
            if (!Aligned(chars, costumes, hairs)) return false;
            PlannedRoster roster{cosGetter, hGetter, costumes, hairs};
            for (size_t i = 0; i < chars.size(); ++i) {
                if (!resolveActor(chars[i], costumes[i], hairs[i], roster.costumes[i], roster.hairs[i])) return false;
            }
            plannedRosters.push_back(std::move(roster));
            return true;
        };

        if (!planRoster("get_CharacterIds", "get_CostumeIds", "get_HairIds") ||
            !planRoster("get_SelectedCharacterIds", "get_SelectedCostumeIds", "get_SelectedHairIds")) {
            Log::ErrorFmt("PhotoRequests: %s unchanged, fallback outfit resolution failed", name.c_str());
            return PreparedRequest(request);
        }
        bool hasSingleActor = false;
        std::string singleCostume, singleHair;
        if (isExpression && !Text(request, "get_CharacterId").empty()) {
            hasSingleActor = true;
            if (!resolveActor(Text(request, "get_CharacterId"), Text(request, "get_CostumeId"),
                              Text(request, "get_HairId"), singleCostume, singleHair)) {
                Log::ErrorFmt("PhotoRequests: %s unchanged, fallback single outfit resolution failed", name.c_str());
                return PreparedRequest(request);
            }
        }
        if (!changed) {
            return PreparedRequest(request);
        }

        const auto originalFingerprint = RequestFingerprint(request);
        auto candidate = CloneRequest(request);
        auto clone = candidate.get();
        if (clone == request) return PreparedRequest(request);
        for (const auto& roster : plannedRosters) {
            if (!Replace(Get(clone, roster.cosGetter), roster.costumes) ||
                !Replace(Get(clone, roster.hairGetter), roster.hairs)) {
                Log::ErrorFmt("PhotoRequests: %s fallback failed to write outfits on clone", name.c_str());
                return PreparedRequest(request);
            }
        }
        if (hasSingleActor &&
            (!SetText(clone, "set_CostumeId", singleCostume) || !SetText(clone, "set_HairId", singleHair))) {
            Log::ErrorFmt("PhotoRequests: %s fallback failed to write single outfit on clone", name.c_str());
            return PreparedRequest(request);
        }
        if (RequestFingerprint(request) != originalFingerprint) {
            Log::ErrorFmt("PhotoRequests: %s fallback clone integrity check failed", name.c_str());
            return PreparedRequest(request);
        }
        if (Config::dbgMode) {
            Log::InfoFmt("PhotoRequests: %s prepared fallback outfits on clone bytes=%d",
                         name.c_str(), Get<int>(clone, "CalculateSize"));
        }
        return candidate;
    }

    int CountPhotoActivitySpots(void* masterActivity) {
        if (!masterActivity) return 0;
        auto motionSet = Get(masterActivity, "get_PhotoShootingMotionSet");
        if (!motionSet) return 0;
        int count = 0;
        if (!Text(motionSet, "get_PhotoShootingMotionId1").empty()) ++count;
        if (!Text(motionSet, "get_PhotoShootingMotionId2").empty()) ++count;
        if (!Text(motionSet, "get_PhotoShootingMotionId3").empty()) ++count;
        return count;
    }

    std::string ExtractTokenBeforeDelimiter(const std::string& value) {
        const auto pos = value.find_first_of("-_");
        return pos == std::string::npos ? value : value.substr(0, pos);
    }

    std::string StageFamily(std::string stageId) {
        if (stageId.starts_with("stage-photo-")) {
            stageId.erase(0, 12);
        } else if (stageId.starts_with("photo_")) {
            stageId.erase(0, 6);
        } else if (stageId.starts_with("stage-")) {
            stageId.erase(0, 6);
        }
        return ExtractTokenBeforeDelimiter(stageId);
    }

    std::string MotionFamily(const std::string& motionSetId) {
        return ExtractTokenBeforeDelimiter(motionSetId);
    }

    std::string ActivityIdFamily(std::string activityId) {
        if (activityId.starts_with("photo_activity-")) {
            activityId.erase(0, 15);
        } else if (activityId.starts_with("photo-promotion-")) {
            activityId.erase(0, 16);
        }
        return ExtractTokenBeforeDelimiter(activityId);
    }

    int CommonPrefixLen(const std::string& a, const std::string& b) {
        const size_t limit = std::min(a.size(), b.size());
        size_t i = 0;
        while (i < limit && a[i] == b[i]) ++i;
        return static_cast<int>(i);
    }

    int CountSetOverlap(const std::set<std::string>& a, const std::set<std::string>& b) {
        int count = 0;
        for (const auto& item : a) {
            if (b.contains(item)) ++count;
        }
        return count;
    }

    bool HasNgCharacterForPhotoActivity(const std::string& activityId, const std::vector<std::string>& chars) {
        if (activityId.empty() || chars.empty()) return false;
        auto master = Find("get_PhotoActivityMaster", activityId);
        if (!master) return false;
        const auto ngIds = Strings(Field(master, "impossibleShootingCharacterIds_"));
        if (ngIds.empty()) return false;
        for (const auto& cid : chars) {
            if (ContainsStr(ngIds, cid)) return true;
        }
        return false;
    }

    PreparedRequest PreparePhotoActivityFallback(void* request, const std::string& name, const Inventory& owned) {
        const auto reqActivityId = Text(request, "get_PhotoActivityId");
        const int reqActionType = MethodOf(request, "get_ActionType") ? Get<int>(request, "get_ActionType") : 0;
        const auto chars = Strings(Get(request, "get_CharacterIds"));
        const auto costumes = Strings(Get(request, "get_CostumeIds"));
        const auto hairs = Strings(Get(request, "get_HairIds"));
        if (chars.empty() || !Aligned(chars, costumes, hairs)) {
            Log::ErrorFmt("PhotoRequests: %s hidden activity=%s unchanged, invalid actor lists",
                          name.c_str(), reqActivityId.c_str());
            return PreparedRequest(request);
        }

        std::vector<ServerPhotoActivityInfo> candidates;
        {
            std::lock_guard lock(photoActivityMutex);
            candidates = serverUnlockedPhotoActivities;
        }
        if (candidates.empty()) {
            Log::ErrorFmt("PhotoRequests: %s hidden activity=%s unchanged, no server-unlocked fallback activities",
                          name.c_str(), reqActivityId.c_str());
            return PreparedRequest(request);
        }

        void* reqMaster = Find("get_PhotoActivityMaster", reqActivityId);
        const auto reqStageId = reqMaster ? Text(reqMaster, "get_StageId") : "";
        const auto reqMotionSetId = reqMaster ? Text(reqMaster, "get_PhotoShootingMotionSetId") : "";
        const auto reqForceCostumeTypeId = reqMaster ? Text(reqMaster, "get_ForceCostumeTypeId") : "";
        std::set<std::string> reqCostumeTypeIds;
        if (reqMaster) {
            for (const auto& ct : Strings(Get(reqMaster, "get_CostumeTypeIds"))) {
                if (!ct.empty()) reqCostumeTypeIds.insert(ct);
            }
        }
        const int reqSpotCount = reqMaster ? CountPhotoActivitySpots(reqMaster) : static_cast<int>(chars.size());
        const int reqOrder = reqMaster ? Get<int>(reqMaster, "get_Order") : 0;
        const auto reqStageFamily = StageFamily(reqStageId);
        const auto reqMotionFamily = MotionFamily(reqMotionSetId);
        const auto reqIdFamily = ActivityIdFamily(reqActivityId);

        const int charCount = static_cast<int>(chars.size());
        std::stable_sort(candidates.begin(), candidates.end(), [&](const ServerPhotoActivityInfo& a, const ServerPhotoActivityInfo& b) {
            const auto rank = [&](const ServerPhotoActivityInfo& info) {
                const int orderDiff = info.order >= reqOrder ? (info.order - reqOrder) : (reqOrder - info.order);
                return std::make_tuple(
                    info.spotCount >= charCount ? 1 : 0,
                    (!reqStageId.empty() && info.stageId == reqStageId) ? 1 : 0,
                    (!reqMotionSetId.empty() && info.motionSetId == reqMotionSetId) ? 1 : 0,
                    (!reqStageFamily.empty() && StageFamily(info.stageId) == reqStageFamily) ? 1 : 0,
                    (!reqMotionFamily.empty() && MotionFamily(info.motionSetId) == reqMotionFamily) ? 1 : 0,
                    (!reqIdFamily.empty() && ActivityIdFamily(info.id) == reqIdFamily) ? 1 : 0,
                    (!reqForceCostumeTypeId.empty() && info.forceCostumeTypeId == reqForceCostumeTypeId) ? 1 : 0,
                    info.actionType == reqActionType ? 1 : 0,
                    CountSetOverlap(reqCostumeTypeIds, info.costumeTypeIds),
                    info.spotCount == reqSpotCount ? 1 : 0,
                    info.isPermanent ? 1 : 0,
                    CommonPrefixLen(reqStageId, info.stageId) + CommonPrefixLen(reqActivityId, info.id),
                    -orderDiff);
            };
            return rank(a) > rank(b);
        });

        const ServerPhotoActivityInfo* chosen = nullptr;
        std::vector<std::string> outCostumes;
        std::vector<std::string> outHairs;
        for (const auto& cand : candidates) {
            if (cand.id == reqActivityId) continue;
            bool allowed = true;
            for (const auto& cid : chars) {
                if (cand.impossibleCharacterIds.contains(cid)) {
                    allowed = false;
                    break;
                }
            }
            if (!allowed) continue;

            void* specifier = Find("get_PhotoActivityMaster", cand.id);
            if (!specifier) continue;

            std::vector<std::string> candCostumes = costumes;
            std::vector<std::string> candHairs = hairs;
            bool outfitsOk = true;
            for (size_t i = 0; i < chars.size(); ++i) {
                if (IsActorOutfitValid(owned, chars[i], costumes[i], hairs[i], specifier, nullptr)) {
                    continue;
                }
                if (FindOwnedOutfitPair(owned, chars[i], costumes[i], hairs[i], specifier,
                                        candCostumes[i], candHairs[i])) {
                    continue;
                }
                if (auto forceActor = BuildForceActorCostume(chars[i], specifier)) {
                    const auto fc = Text(forceActor, "get_CostumeId");
                    const auto fh = Text(forceActor, "get_HairId");
                    if (!fc.empty() && !fh.empty()) {
                        candCostumes[i] = fc;
                        candHairs[i] = fh;
                        continue;
                    }
                }
                outfitsOk = false;
                break;
            }
            if (outfitsOk) {
                chosen = &cand;
                outCostumes = std::move(candCostumes);
                outHairs = std::move(candHairs);
                break;
            }
        }

        if (!chosen) {
            Log::ErrorFmt("PhotoRequests: %s hidden activity=%s unchanged, no compatible fallback activity found",
                          name.c_str(), reqActivityId.c_str());
            return PreparedRequest(request);
        }

        const auto originalFingerprint = RequestFingerprint(request);
        auto candidate = CloneRequest(request);
        auto clone = candidate.get();
        if (clone == request) return PreparedRequest(request);

        if (!SetText(clone, "set_PhotoActivityId", chosen->id) ||
            !Set<int>(clone, "set_ActionType", chosen->actionType)) {
            Log::ErrorFmt("PhotoRequests: %s failed to write fallback activity=%s on clone",
                          name.c_str(), chosen->id.c_str());
            return PreparedRequest(request);
        }
        if ((outCostumes != costumes || outHairs != hairs) &&
            (!Replace(Get(clone, "get_CostumeIds"), outCostumes) ||
             !Replace(Get(clone, "get_HairIds"), outHairs))) {
            Log::ErrorFmt("PhotoRequests: %s failed to write fallback outfits for activity=%s on clone",
                          name.c_str(), chosen->id.c_str());
            return PreparedRequest(request);
        }
        if (RequestFingerprint(request) != originalFingerprint) {
            Log::ErrorFmt("PhotoRequests: %s hidden activity clone integrity check failed", name.c_str());
            return PreparedRequest(request);
        }
        if (Config::dbgMode) {
            Log::InfoFmt("PhotoRequests: %s substituted hidden activity=%s(type=%d) -> fallback=%s(type=%d) chars=%zu bytes=%d",
                         name.c_str(), reqActivityId.c_str(), reqActionType,
                         chosen->id.c_str(), chosen->actionType, chars.size(), Get<int>(clone, "CalculateSize"));
        }
        return candidate;
    }

    std::vector<ServerPhotoExpressionInfo> RankExpressionFallbacks(const std::string& reqExprId,
                                                                   int charCount,
                                                                   const std::set<int>& requiredPoseTypes) {
        std::vector<ServerPhotoExpressionInfo> candidates;
        {
            std::lock_guard lock(photoActivityMutex);
            candidates = serverUnlockedPhotoExpressions;
        }
        void* reqMaster = Find("get_PhotoExpressionMaster", reqExprId);
        const auto reqStageId = reqMaster ? Text(reqMaster, "get_StageId") : "";
        const auto reqForceCostumeTypeId = reqMaster ? Text(reqMaster, "get_ForceCostumeTypeId") : "";
        std::set<std::string> reqCostumeTypeIds;
        if (reqMaster) {
            for (const auto& ct : Strings(Get(reqMaster, "get_CostumeTypeIds"))) {
                if (!ct.empty()) reqCostumeTypeIds.insert(ct);
            }
        }
        const int reqOrder = reqMaster ? Get<int>(reqMaster, "get_Order") : 0;
        const auto reqStageFamily = StageFamily(reqStageId);

        std::stable_sort(candidates.begin(), candidates.end(), [&](const ServerPhotoExpressionInfo& a, const ServerPhotoExpressionInfo& b) {
            const auto supportsAllPoseTypes = [&](const ServerPhotoExpressionInfo& info) {
                for (int needed : requiredPoseTypes) {
                    if (needed == 0) continue;
                    bool found = false;
                    for (const auto& pos : info.stagePositions) {
                        if (pos.second == needed) {
                            found = true;
                            break;
                        }
                    }
                    if (!found) return 0;
                }
                return 1;
            };
            const auto rank = [&](const ServerPhotoExpressionInfo& info) {
                const int orderDiff = info.order >= reqOrder ? (info.order - reqOrder) : (reqOrder - info.order);
                const bool sameNonGenericStageFamily =
                    !reqStageFamily.empty() && reqStageFamily != "studio" &&
                    StageFamily(info.stageId) == reqStageFamily;
                return std::make_tuple(
                    info.characterAmounts.contains(charCount) ? 1 : 0,
                    supportsAllPoseTypes(info),
                    (!reqStageId.empty() && info.stageId == reqStageId) ? 1 : 0,
                    sameNonGenericStageFamily ? 1 : 0,
                    (!reqForceCostumeTypeId.empty() && info.forceCostumeTypeId == reqForceCostumeTypeId) ? 1 : 0,
                    info.isPermanent ? 1 : 0,
                    static_cast<int>(info.stagePositions.size()),
                    CountSetOverlap(reqCostumeTypeIds, info.costumeTypeIds),
                    CommonPrefixLen(reqStageId, info.stageId) + CommonPrefixLen(reqExprId, info.id),
                    -orderDiff);
            };
            return rank(a) > rank(b);
        });
        return candidates;
    }

    PreparedRequest PrepareCheckExpressionFallback(void* request, const Inventory& owned) {
        const auto reqExprId = Text(request, "get_PhotoExpressionId");
        const auto chars = Strings(Get(request, "get_CharacterIds"));
        const auto costumes = Strings(Get(request, "get_CostumeIds"));
        const auto hairs = Strings(Get(request, "get_HairIds"));
        const auto singleChar = Text(request, "get_CharacterId");
        const auto singleCostume = Text(request, "get_CostumeId");
        const auto singleHair = Text(request, "get_HairId");
        const bool hasRoster = !chars.empty();
        const bool hasSingle = !singleChar.empty();
        if ((!hasRoster && !hasSingle) || (hasRoster && !Aligned(chars, costumes, hairs))) {
            Log::ErrorFmt("PhotoRequests: PhotoCheckExpressionShootingRequest hidden expr=%s unchanged, invalid actors",
                          reqExprId.c_str());
            return PreparedRequest(request);
        }

        const int charCount = hasRoster ? static_cast<int>(chars.size()) : 1;
        const auto candidates = RankExpressionFallbacks(reqExprId, charCount, {});
        for (const auto& cand : candidates) {
            if (cand.id == reqExprId) continue;
            void* specifier = Find("get_PhotoExpressionMaster", cand.id);
            if (!specifier) continue;
            const auto preferredPoseTypes = CollectExpressionPoseTypes(specifier);

            const auto resolveOne = [&](const std::string& cid, const std::string& rc, const std::string& rh,
                                        std::string& oc, std::string& oh) -> bool {
                if (IsActorOutfitValid(owned, cid, rc, rh, specifier, nullptr)) {
                    oc = rc;
                    oh = rh;
                    return true;
                }
                if (FindOwnedOutfitPair(owned, cid, rc, rh, specifier, oc, oh, nullptr, preferredPoseTypes, false)) {
                    return true;
                }
                if (auto forceActor = BuildForceActorCostume(cid, specifier)) {
                    oc = Text(forceActor, "get_CostumeId");
                    oh = Text(forceActor, "get_HairId");
                    if (!oc.empty() && !oh.empty()) return true;
                }
                return false;
            };

            std::vector<std::string> outCostumes = costumes;
            std::vector<std::string> outHairs = hairs;
            bool ok = true;
            if (hasRoster) {
                for (size_t i = 0; i < chars.size(); ++i) {
                    if (!resolveOne(chars[i], costumes[i], hairs[i], outCostumes[i], outHairs[i])) {
                        ok = false;
                        break;
                    }
                }
            }
            std::string outSingleCostume = singleCostume;
            std::string outSingleHair = singleHair;
            if (ok && hasSingle && !resolveOne(singleChar, singleCostume, singleHair, outSingleCostume, outSingleHair)) {
                ok = false;
            }
            if (!ok) continue;

            const auto originalFingerprint = RequestFingerprint(request);
            auto candidate = CloneRequest(request);
            auto clone = candidate.get();
            if (clone == request) return PreparedRequest(request);
            if (!SetText(clone, "set_PhotoExpressionId", cand.id)) {
                return PreparedRequest(request);
            }
            if (hasRoster && (outCostumes != costumes || outHairs != hairs) &&
                (!Replace(Get(clone, "get_CostumeIds"), outCostumes) ||
                 !Replace(Get(clone, "get_HairIds"), outHairs))) {
                return PreparedRequest(request);
            }
            if (hasSingle && (outSingleCostume != singleCostume || outSingleHair != singleHair) &&
                (!SetText(clone, "set_CostumeId", outSingleCostume) ||
                 !SetText(clone, "set_HairId", outSingleHair))) {
                return PreparedRequest(request);
            }
            if (RequestFingerprint(request) != originalFingerprint) {
                Log::Error("PhotoRequests: PhotoCheckExpressionShootingRequest hidden expr clone integrity failed");
                return PreparedRequest(request);
            }
            if (Config::dbgMode) {
                Log::InfoFmt("PhotoRequests: PhotoCheckExpressionShootingRequest substituted hidden expr=%s -> fallback=%s chars=%d bytes=%d",
                             reqExprId.c_str(), cand.id.c_str(), charCount, Get<int>(clone, "CalculateSize"));
            }
            return candidate;
        }
        Log::ErrorFmt("PhotoRequests: PhotoCheckExpressionShootingRequest hidden expr=%s unchanged, no compatible fallback",
                      reqExprId.c_str());
        return PreparedRequest(request);
    }

    PreparedRequest PrepareCreateExpressionFallback(void* request, const Inventory& owned) {
        const auto reqExprId = Text(request, "get_PhotoExpressionId");
        const auto chars = Strings(Get(request, "get_CharacterIds"));
        const int charCount = !chars.empty() ? static_cast<int>(chars.size())
                                             : (!Text(request, "get_CharacterId").empty() ? 1 : 0);
        if (charCount <= 0) return PreparedRequest(request);

        void* origMaster = Find("get_PhotoExpressionMaster", reqExprId);
        std::set<int> requiredPoseTypes;
        if (origMaster) {
            for (auto param : Items(Get(request, "get_CreateExpressionShootingParams"))) {
                int poseType = 0;
                if (ResolveExpressionStagePoseType(origMaster, Get<int>(param, "get_StagePositionNumber"), poseType) &&
                    poseType != 0) {
                    requiredPoseTypes.insert(poseType);
                }
            }
        }

        const auto candidates = RankExpressionFallbacks(reqExprId, charCount, requiredPoseTypes);
        for (const auto& cand : candidates) {
            if (cand.id == reqExprId || cand.stagePositions.empty()) continue;
            void* fallbackMaster = Find("get_PhotoExpressionMaster", cand.id);
            if (!fallbackMaster) continue;
            auto prepared = PrepareExpressionPoseRequest(request, owned, fallbackMaster, cand.id, &cand.stagePositions);
            if (prepared.get() != request) {
                return prepared;
            }
        }
        Log::ErrorFmt("PhotoRequests: PhotoCreateExpressionShootingsRequest hidden expr=%s unchanged, no compatible fallback",
                      reqExprId.c_str());
        return PreparedRequest(request);
    }

    void* ResolveActivityStartSpecifier(void* request, const std::string& name,
                                        std::string& outKind, std::string& outSceneId) {
        const auto info = [](const char* getter) -> void* {
            auto method = Il2cppUtils::GetMethod("Assembly-CSharp.dll", "Solis.Common.User", "UserDataManager", getter);
            return method ? reinterpret_cast<void* (*)(void*)>(method->function)(method->address) : nullptr;
        };
        if (name == "ActivityStartPromotionRequest") {
            outKind = "Promotion";
            outSceneId = Text(request, "get_ActivityPromotionId");
            for (auto item : Items(Get(info("get_PromotionInfo"), "get_Promotions"))) {
                if (Text(item, "get_Id") == outSceneId) return item;
            }
            return nullptr;
        }
        if (name == "ActivityStartFanEventRequest") {
            outKind = "FanEvent";
            outSceneId = Text(request, "get_ActivityFanEventId");
            for (auto item : Items(Get(info("get_FanEventInfo"), "get_FanEvents"))) {
                if (Text(item, "get_Id") == outSceneId) return item;
            }
            return nullptr;
        }
        if (name == "ActivityStartRefreshRequest") {
            outKind = "Refresh";
            const auto refreshId = Text(request, "get_ActivityRefreshId");
            const int level = Get<int>(request, "get_ActivityRefreshLevel");
            outSceneId = refreshId + "/" + std::to_string(level);
            for (auto refresh : Items(Get(info("get_RefreshInfo"), "get_Refreshes"))) {
                if (Text(refresh, "get_Id") != refreshId) continue;
                for (auto row : Items(Get(refresh, "get_Levels"))) {
                    if (Get<int>(row, "get_Level") == level) return row;
                }
            }
            return nullptr;
        }
        return nullptr;
    }

    bool IsDeckRequestName(const std::string& name) {
        return name == "DeckSaveRequest" ||
               name == "LeagueSaveDeckRequest" ||
               name == "DiceSaveDeckRequest" ||
               name == "RaceSaveDeckRequest" ||
               name == "MarathonDeckSaveRequest" ||
               name == "MarathonRaidDeckSaveRequest" ||
               name == "MarathonBuddyDeckRequest" ||
               name == "MarathonListDeckRequest" ||
               name == "MarathonQuestStartRequest" ||
               name == "MarathonQuestListAssetRequest" ||
               name == "QuestStartRequest" ||
               name == "QuestListAssetRequest" ||
               name == "DreamStartQuestRequest";
    }

    PreparedRequest PrepareDeckRequest(void* request, const std::string& name, const Inventory& owned) {
        std::string deckKey;
        const bool isSaveDeck = name == "DeckSaveRequest" ||
                                name == "LeagueSaveDeckRequest" ||
                                name == "DiceSaveDeckRequest" ||
                                name == "RaceSaveDeckRequest" ||
                                name == "MarathonDeckSaveRequest" ||
                                name == "MarathonRaidDeckSaveRequest";
        if (name == "DeckSaveRequest") {
            deckKey = "Deck/" + std::to_string(Get<int>(request, "get_Number"));
        } else if (name == "LeagueSaveDeckRequest") {
            deckKey = "League/" + Text(request, "get_SeasonId") + "/" + std::to_string(Get<int>(request, "get_DeckType"));
        } else if (name == "DiceSaveDeckRequest") {
            deckKey = "Dice/" + std::to_string(Get<int>(request, "get_Number"));
        } else if (name == "RaceSaveDeckRequest") {
            deckKey = "Race/" + std::to_string(Get<int>(request, "get_Number"));
        } else if (name == "MarathonDeckSaveRequest" || name == "MarathonRaidDeckSaveRequest") {
            deckKey = "Marathon/" + std::to_string(Get<int>(request, "get_Number"));
        } else if (name == "QuestStartRequest" || name == "QuestListAssetRequest" || name == "DreamStartQuestRequest") {
            deckKey = "Deck/" + std::to_string(Get<int>(request, "get_DeckNumber"));
        } else if (name == "MarathonQuestStartRequest" || name == "MarathonQuestListAssetRequest") {
            deckKey = "Marathon/" + std::to_string(Get<int>(request, "get_DeckNumber"));
        }

        if (!deckKey.empty()) {
            std::lock_guard lock(deckVisualMutex);
            activeLiveDeckKey = deckKey;
        }

        struct PositionListRef {
            const char* listGetter;
            int buddyDeckIndex; // -1 for top-level list
        };
        struct PlannedPositionFix {
            size_t listRefIndex;
            size_t itemIndex;
            std::string costumeId;
            std::string hairId;
        };

        std::vector<PositionListRef> listRefs;
        std::vector<std::vector<void*>> rawLists;
        const auto addTopList = [&](const char* getter) {
            if (!MethodOf(request, getter)) return;
            auto list = Get(request, getter);
            if (!list) return;
            listRefs.push_back({getter, -1});
            rawLists.push_back(Items(list));
        };
        addTopList("get_UserDeckPositions");
        addTopList("get_DeckPositions");
        addTopList("get_UserBuddyDeckPositions");
        if (MethodOf(request, "get_MarathonBuddyDecks")) {
            auto decks = Items(Get(request, "get_MarathonBuddyDecks"));
            for (size_t di = 0; di < decks.size(); ++di) {
                if (!decks[di]) continue;
                auto list = Get(decks[di], "get_UserBuddyDeckPositions");
                if (!list) continue;
                listRefs.push_back({"get_UserBuddyDeckPositions", static_cast<int>(di)});
                rawLists.push_back(Items(list));
            }
        }

        std::vector<PlannedPositionFix> fixes;
        std::map<int, DeckVisualSlot> savedSlots;
        std::set<int> clearedPositions;

        for (size_t li = 0; li < rawLists.size(); ++li) {
            const auto& positions = rawLists[li];
            for (size_t pi = 0; pi < positions.size(); ++pi) {
                void* pos = positions[pi];
                if (!pos) continue;
                if (!Text(pos, "get_BuddyUserId").empty()) continue;

                const int positionNum = Get<int>(pos, "get_Position");
                const auto cardId = Text(pos, "get_CardId");
                const auto costumeId = Text(pos, "get_CostumeId");
                const auto hairId = Text(pos, "get_HairId");

                if (cardId.empty() || (costumeId.empty() && hairId.empty())) {
                    if (isSaveDeck && !deckKey.empty()) clearedPositions.insert(positionNum);
                    continue;
                }

                auto cardMaster = Find("get_CardMaster", cardId);
                const auto characterId = Text(cardMaster, "get_CharacterId");
                if (characterId.empty() || !owned.actors.contains(characterId)) continue;

                bool alreadyValid = false;
                if (!costumeId.empty() && !hairId.empty()) {
                    alreadyValid = IsActorOutfitValid(owned, characterId, costumeId, hairId, nullptr, nullptr);
                } else if (!costumeId.empty()) {
                    alreadyValid = owned.costumes.contains(costumeId) &&
                                   CostumeAllowed(Find("get_CostumeMaster", costumeId), nullptr, characterId);
                } else {
                    const auto& liveCos = owned.actors.at(characterId).liveCostume;
                    alreadyValid = owned.hairs.contains(hairId) &&
                                   HairAllowed(Find("get_HairMaster", hairId), characterId, liveCos);
                }

                if (alreadyValid) {
                    if (isSaveDeck && !deckKey.empty()) clearedPositions.insert(positionNum);
                    continue;
                }

                std::string chosenCostume, chosenHair;
                if (!FindOwnedOutfitPair(owned, characterId, costumeId, hairId, nullptr, chosenCostume, chosenHair)) {
                    Log::ErrorFmt("PhotoRequests: %s unchanged, no owned outfit for deck card=%s char=%s",
                                  name.c_str(), cardId.c_str(), characterId.c_str());
                    return PreparedRequest(request);
                }

                if (isSaveDeck && !deckKey.empty() && (!costumeId.empty() || !hairId.empty())) {
                    savedSlots[positionNum] = {cardId, characterId, costumeId, hairId};
                }
                fixes.push_back({li, pi, costumeId.empty() ? "" : chosenCostume, hairId.empty() ? "" : chosenHair});
            }
        }

        if (isSaveDeck && !deckKey.empty()) {
            std::lock_guard lock(deckVisualMutex);
            LoadDeckVisualsLocked();
            auto itDeck = deckVisuals.find(deckKey);
            bool dirty = false;
            if (itDeck != deckVisuals.end()) {
                for (auto it = itDeck->second.begin(); it != itDeck->second.end(); ) {
                    if (!savedSlots.contains(it->first)) {
                        it = itDeck->second.erase(it);
                        dirty = true;
                    } else {
                        ++it;
                    }
                }
            }
            if (!savedSlots.empty()) {
                auto& deckMap = deckVisuals[deckKey];
                for (const auto& [pos, slot] : savedSlots) {
                    const auto it = deckMap.find(pos);
                    if (it == deckMap.end() || it->second.cardId != slot.cardId ||
                        it->second.costumeId != slot.costumeId || it->second.hairId != slot.hairId) {
                        deckMap[pos] = slot;
                        dirty = true;
                    }
                }
            } else if (itDeck != deckVisuals.end() && itDeck->second.empty()) {
                deckVisuals.erase(itDeck);
            }
            if (dirty) SaveDeckVisualsLocked();
        }

        if (fixes.empty()) {
            if (Config::dbgMode) {
                Log::InfoFmt("PhotoRequests: %s forwarded original (deck outfits owned)", name.c_str());
            }
            return PreparedRequest(request);
        }

        auto candidate = CloneRequest(request);
        auto clone = candidate.get();
        if (clone == request) return PreparedRequest(request);

        std::vector<void*> cloneBuddyDecks;
        if (MethodOf(clone, "get_MarathonBuddyDecks")) {
            cloneBuddyDecks = Items(Get(clone, "get_MarathonBuddyDecks"));
        }

        for (const auto& fix : fixes) {
            const auto& ref = listRefs[fix.listRefIndex];
            void* targetList = nullptr;
            if (ref.buddyDeckIndex < 0) {
                targetList = Get(clone, ref.listGetter);
            } else if (static_cast<size_t>(ref.buddyDeckIndex) < cloneBuddyDecks.size()) {
                targetList = Get(cloneBuddyDecks[ref.buddyDeckIndex], ref.listGetter);
            }
            auto cloneItems = Items(targetList);
            if (fix.itemIndex >= cloneItems.size() || !cloneItems[fix.itemIndex]) {
                Log::ErrorFmt("PhotoRequests: %s failed to locate cloned deck position", name.c_str());
                return PreparedRequest(request);
            }
            void* clonePos = cloneItems[fix.itemIndex];
            if ((!fix.costumeId.empty() && !SetText(clonePos, "set_CostumeId", fix.costumeId)) ||
                (!fix.hairId.empty() && !SetText(clonePos, "set_HairId", fix.hairId))) {
                Log::ErrorFmt("PhotoRequests: %s failed to write owned outfit on cloned deck position", name.c_str());
                return PreparedRequest(request);
            }
        }

        if (Config::dbgMode) {
            Log::InfoFmt("PhotoRequests: %s prepared fast on clone deck=%s sanitized=%zu savedVisual=%zu bytes=%d",
                         name.c_str(), deckKey.c_str(), fixes.size(), savedSlots.size(), Get<int>(clone, "CalculateSize"));
        }
        return candidate;
    }

    PreparedRequest PrepareActivityStart(void* request, const std::string& name, const Inventory& owned) {
        std::string kind, sceneId;
        void* specifier = ResolveActivityStartSpecifier(request, name, kind, sceneId);
        if (!specifier || sceneId.empty()) {
            Log::ErrorFmt("PhotoRequests: %s unchanged, activity specifier %s/%s not found",
                          name.c_str(), kind.c_str(), sceneId.c_str());
            return PreparedRequest(request);
        }
        const auto chars = Strings(Get(request, "get_CharacterIds"));
        const auto costumes = Strings(Get(request, "get_CostumeIds"));
        const auto hairs = Strings(Get(request, "get_HairIds"));
        if (chars.empty() || !Aligned(chars, costumes, hairs)) {
            Log::ErrorFmt("PhotoRequests: %s unchanged, invalid actor lists", name.c_str());
            return PreparedRequest(request);
        }

        auto outCostumes = costumes;
        auto outHairs = hairs;
        ActivityVisualRecord visualRecord;
        visualRecord.sceneId = sceneId;
        bool changed = false;

        for (size_t i = 0; i < chars.size(); ++i) {
            const auto& cid = chars[i];
            const auto& selCostume = costumes[i];
            const auto& selHair = hairs[i];
            auto selCostumeMaster = Find("get_CostumeMaster", selCostume);
            const bool matchesType = selCostumeMaster && validateCostume &&
                                     validateCostume(specifier, selCostumeMaster, nullptr);
            const bool hasSdAsset = selCostumeMaster && !Text(selCostumeMaster, "get_SdAssetId").empty();
            if (!cid.empty() && !selCostume.empty() && !selHair.empty() && hasSdAsset) {
                visualRecord.outfits[cid] = {selCostume, selHair};
            }

            std::string chosenCostume, chosenHair;
            if (matchesType) {
                if (owned.costumes.contains(selCostume) && owned.hairs.contains(selHair) &&
                    CostumeAllowed(selCostumeMaster, specifier, cid) &&
                    HairAllowed(Find("get_HairMaster", selHair), cid, selCostume)) {
                    chosenCostume = selCostume;
                    chosenHair = selHair;
                } else if (!FindOwnedOutfitPair(owned, cid, selCostume, selHair, specifier, chosenCostume, chosenHair)) {
                    if (auto forceActor = BuildForceActorCostume(cid, specifier)) {
                        chosenCostume = Text(forceActor, "get_CostumeId");
                        chosenHair = Text(forceActor, "get_HairId");
                    }
                }
            } else {
                // Non-matching costume on restricted schedule: send the schedule's rental outfit
                // to the server while keeping the user's selected outfit for SD display (if SD asset exists).
                if (auto forceActor = BuildForceActorCostume(cid, specifier)) {
                    chosenCostume = Text(forceActor, "get_CostumeId");
                    chosenHair = Text(forceActor, "get_HairId");
                }
                if (chosenCostume.empty() || chosenHair.empty()) {
                    FindOwnedOutfitPair(owned, cid, selCostume, selHair, specifier, chosenCostume, chosenHair);
                }
            }

            if (chosenCostume.empty() || chosenHair.empty()) {
                Log::ErrorFmt("PhotoRequests: %s unchanged, no valid outfit for %s in %s/%s",
                              name.c_str(), cid.c_str(), kind.c_str(), sceneId.c_str());
                return PreparedRequest(request);
            }
            if (chosenCostume != selCostume || chosenHair != selHair) {
                outCostumes[i] = chosenCostume;
                outHairs[i] = chosenHair;
                changed = true;
            }
        }

        const size_t visualCount = visualRecord.outfits.size();
        {
            std::lock_guard lock(activityVisualMutex);
            LoadActivityVisualsLocked();
            if (visualRecord.outfits.empty()) {
                activityVisuals.erase(kind);
            } else {
                activityVisuals[kind] = std::move(visualRecord);
            }
            SaveActivityVisualsLocked();
        }
        if (Config::dbgMode) {
            Log::InfoFmt("ActivityVisual: recorded %s/%s matching=%zu/%zu",
                         kind.c_str(), sceneId.c_str(), visualCount, chars.size());
        }

        if (!changed) {
            if (Config::dbgMode) {
                Log::InfoFmt("PhotoRequests: %s forwarded original (activity entry valid)", name.c_str());
            }
            return PreparedRequest(request);
        }

        const auto originalFingerprint = RequestFingerprint(request);
        auto candidate = CloneRequest(request);
        auto clone = candidate.get();
        if (clone == request) return PreparedRequest(request);
        if (!Replace(Get(clone, "get_CostumeIds"), outCostumes) ||
            !Replace(Get(clone, "get_HairIds"), outHairs)) {
            Log::ErrorFmt("PhotoRequests: %s failed to write activity outfits on clone", name.c_str());
            return PreparedRequest(request);
        }
        if (RequestFingerprint(request) != originalFingerprint ||
            ActivityIdentity(clone) != ActivityIdentity(request)) {
            Log::ErrorFmt("PhotoRequests: %s activity clone integrity check failed", name.c_str());
            return PreparedRequest(request);
        }
        if (Config::dbgMode) {
            Log::InfoFmt("PhotoRequests: %s prepared fast on clone, actors=%zu visual-overrides=%zu bytes=%d",
                         name.c_str(), chars.size(), visualCount, Get<int>(clone, "CalculateSize"));
            Log::DebugFmt("PhotoRequests: prepared activity=%s", Text(clone, "ToString").c_str());
        }
        return candidate;
    }
}

    void CaptureInitial(void* response) {
        if (!response || std::string(Il2cppUtils::get_class_from_instance(response)->name) != "UserGetResponse") return;
        if (auto userPublic = Get(response, "get_UserPublic")) {
            const auto uid = Text(userPublic, "get_PublicUserId");
            if (!uid.empty()) {
                std::lock_guard lock(deckVisualMutex);
                selfPublicUserId = uid;
            }
        }
        Inventory fresh;
        if (!ReadInventory(response, fresh, true)) return;
        std::lock_guard lock(inventoryMutex);
        inventory = std::move(fresh);
        if (Config::dbgMode) {
            Log::InfoFmt("PhotoRequests: server inventory ready=%d actors=%zu costumes=%zu hairs=%zu poses=%zu",
                         inventory.ready, inventory.actors.size(), inventory.costumes.size(), inventory.hairs.size(), inventory.poses.size());
        }
    }

    void CaptureUpdate(void* data) {
        if (!data || std::string(Il2cppUtils::get_class_from_instance(data)->name) != "UpdatedData") return;
        std::lock_guard lock(inventoryMutex);
        if (inventory.ready) {
            ReadInventory(data, inventory, false);
        }
    }

    void CaptureAvailability(void* response) {
        if (!response) return;
        const std::string name = Il2cppUtils::get_class_from_instance(response)->name;
        if (name != "PhotoListSpecialShootingResponse") return;
        SceneCatalog additional;
        for (auto item : Items(Get(response, "get_Activities"))) {
            const auto id = std::to_string(Get<int>(item, "get_ActionType"));
            if (id.empty()) continue;
            additional[SceneKey("SpecialPhotoActivity", id)] = ReadSpecialActivityRules(item, id);
        }
        if (!additional.empty()) {
            std::lock_guard lock(specialSceneMutex);
            for (auto& [key, scene] : additional) specialScenes[key] = std::move(scene);
        }
    }

    void ApplyActivityVisualOutfits(void* progress) {
        if (!progress || !Config::unlockAllLiveCostume) return;
        auto klass = Il2cppUtils::get_class_from_instance(progress);
        if (!klass || !klass->name) return;
        const std::string className = klass->name;
        std::string kind, sceneId;
        if (className == "PromotionProgress") {
            kind = "Promotion";
            sceneId = Text(progress, "get_ActivityPromotionId");
        } else if (className == "RefreshProgress") {
            kind = "Refresh";
            sceneId = Text(progress, "get_ActivityRefreshId") + "/" +
                      std::to_string(Get<int>(progress, "get_ActivityRefreshLevel"));
        } else if (className == "FanEventProgress") {
            kind = "FanEvent";
            sceneId = Text(progress, "get_ActivityFanEventId");
        } else {
            return;
        }
        if (sceneId.empty()) return;

        ActivityVisualRecord saved;
        {
            std::lock_guard lock(activityVisualMutex);
            LoadActivityVisualsLocked();
            const auto it = activityVisuals.find(kind);
            if (it == activityVisuals.end() || it->second.sceneId != sceneId) return;
            saved = it->second;
        }

        const auto characters = Items(Get(progress, "get_Characters"));
        int applied = 0;
        for (auto info : characters) {
            const auto cid = Text(info, "get_CharacterId");
            const auto found = saved.outfits.find(cid);
            if (found == saved.outfits.end()) continue;
            const auto& [costumeId, hairId] = found->second;
            if (costumeId.empty() || hairId.empty()) continue;
            const auto currentCostume = Text(info, "get_CostumeId");
            const auto currentHair = Text(info, "get_HairId");
            if (currentCostume != costumeId || currentHair != hairId) {
                if (SetText(info, "set_CostumeId", costumeId) && SetText(info, "set_HairId", hairId)) {
                    ++applied;
                }
            }
        }
        if (applied > 0 && Config::dbgMode) {
            Log::InfoFmt("ActivityVisual: applied %s/%s overrides=%d/%zu",
                         kind.c_str(), sceneId.c_str(), applied, characters.size());
        }
    }

    void ApplyDeckVisualOutfit(void* deckPosition) {
        if (!deckPosition || !Config::unlockAllLiveCostume) return;
        auto klass = Il2cppUtils::get_class_from_instance(deckPosition);
        if (!klass || !klass->name) return;
        const std::string className = klass->name;
        std::string deckKey;
        if (className == "UserDeckPosition") {
            deckKey = "Deck/" + std::to_string(Get<int>(deckPosition, "get_Number"));
        } else if (className == "UserLeagueDeckPosition") {
            deckKey = "League/" + Text(deckPosition, "get_LeagueSeasonId") + "/" +
                      std::to_string(Get<int>(deckPosition, "get_DeckType"));
        } else {
            return;
        }
        const int position = Get<int>(deckPosition, "get_Position");
        const auto cardId = Text(deckPosition, "get_CardId");
        if (cardId.empty()) return;

        DeckVisualSlot saved;
        {
            std::lock_guard lock(deckVisualMutex);
            LoadDeckVisualsLocked();
            const auto deckIt = deckVisuals.find(deckKey);
            if (deckIt == deckVisuals.end()) return;
            const auto slotIt = deckIt->second.find(position);
            if (slotIt == deckIt->second.end() || slotIt->second.cardId != cardId) return;
            saved = slotIt->second;
        }
        if (saved.costumeId.empty() && saved.hairId.empty()) return;
        bool changed = false;
        if (!saved.costumeId.empty() && Text(deckPosition, "get_CostumeId") != saved.costumeId) {
            if (SetText(deckPosition, "set_CostumeId", saved.costumeId)) changed = true;
        }
        if (!saved.hairId.empty() && Text(deckPosition, "get_HairId") != saved.hairId) {
            if (SetText(deckPosition, "set_HairId", saved.hairId)) changed = true;
        }
        if (changed && Config::dbgMode) {
            Log::InfoFmt("DeckVisual: applied %s pos=%d card=%s -> (%s,%s)",
                         deckKey.c_str(), position, cardId.c_str(),
                         saved.costumeId.c_str(), saved.hairId.c_str());
        }
    }

    void ApplyLiveVisualOutfits(void* liveMessage) {
        if (!liveMessage || !Config::unlockAllLiveCostume) return;
        auto klass = Il2cppUtils::get_class_from_instance(liveMessage);
        if (!klass || !klass->name) return;
        const std::string className = klass->name;

        std::map<std::string, std::map<int, DeckVisualSlot>> snapshot;
        std::string activeKey;
        std::string selfUid;
        {
            std::lock_guard lock(deckVisualMutex);
            LoadDeckVisualsLocked();
            if (deckVisuals.empty()) return;
            snapshot = deckVisuals;
            activeKey = activeLiveDeckKey;
            selfUid = selfPublicUserId;
        }

        const auto findByCard = [&](const std::string& cardId, DeckVisualSlot& out) -> bool {
            if (cardId.empty()) return false;
            if (!activeKey.empty()) {
                if (const auto deckIt = snapshot.find(activeKey); deckIt != snapshot.end()) {
                    for (const auto& [pos, slot] : deckIt->second) {
                        if (slot.cardId == cardId) { out = slot; return true; }
                    }
                }
            }
            for (const auto& [key, slots] : snapshot) {
                for (const auto& [pos, slot] : slots) {
                    if (slot.cardId == cardId) { out = slot; return true; }
                }
            }
            return false;
        };

        if (className == "LiveUserInfo") {
            const int index = Get<int>(liveMessage, "get_Index");
            const bool isNpc = Get<bool>(liveMessage, "get_IsNpc");
            const auto userId = Text(liveMessage, "get_UserId");
            const bool isSelf = (!selfUid.empty() && !userId.empty())
                ? (userId == selfUid)
                : (index == 1 && !isNpc);
            if (!isSelf) return;
            auto userDeck = Get(liveMessage, "get_UserDeck");
            if (!userDeck) return;
            int applied = 0;
            const auto cards = Items(Get(userDeck, "get_Cards"));
            for (auto card : cards) {
                if (!card) continue;
                if (Get<bool>(card, "get_IsFriendBuddy") || Get<bool>(card, "get_IsTourScout")) continue;
                DeckVisualSlot saved;
                if (!findByCard(Text(card, "get_CardId"), saved)) continue;
                bool cardApplied = false;
                if (!saved.costumeId.empty() && SetText(card, "set_DisplayCostumeId", saved.costumeId)) {
                    cardApplied = true;
                }
                if (!saved.hairId.empty() && SetText(card, "set_DisplayHairId", saved.hairId)) {
                    cardApplied = true;
                }
                if (cardApplied) ++applied;
            }
            if (applied > 0 && Config::dbgMode) {
                Log::InfoFmt("DeckVisual: applied LiveUserInfo idx=%d overrides=%d/%zu deck=%s",
                             index, applied, cards.size(), activeKey.c_str());
            }
            return;
        }

        if (className == "QuestListAssetResponse" ||
            className == "MarathonQuestListAssetResponse" ||
            className == "RaceQuestListAssetResponse") {
            if (activeKey.empty()) return;
            const auto deckIt = snapshot.find(activeKey);
            if (deckIt == snapshot.end()) return;
            int applied = 0;
            std::set<int> usedPositions;
            const auto assets = Items(Get(liveMessage, "get_CharacterAssets"));
            for (auto info : assets) {
                if (!info) continue;
                const auto cid = Text(info, "get_CharacterId");
                if (cid.empty()) continue;
                const DeckVisualSlot* chosen = nullptr;
                int chosenPos = -1;
                for (const auto& [pos, slot] : deckIt->second) {
                    if (slot.characterId == cid && !usedPositions.contains(pos)) {
                        chosen = &slot;
                        chosenPos = pos;
                        break;
                    }
                }
                if (!chosen) continue;
                bool infoApplied = false;
                if (!chosen->costumeId.empty() && SetText(info, "set_CostumeId", chosen->costumeId)) {
                    infoApplied = true;
                }
                if (!chosen->hairId.empty() && SetText(info, "set_HairId", chosen->hairId)) {
                    infoApplied = true;
                }
                if (infoApplied) {
                    usedPositions.insert(chosenPos);
                    ++applied;
                }
            }
            if (applied > 0 && Config::dbgMode) {
                Log::InfoFmt("DeckVisual: applied %s asset overrides=%d/%zu deck=%s",
                             className.c_str(), applied, assets.size(), activeKey.c_str());
            }
        }
    }

    void CapturePhotoListShooting(void* response) {
        if (!response) return;
        auto activitiesList = Get(response, "get_Activities");
        if (!activitiesList) return;

        std::vector<ServerPhotoActivityInfo> realUnlocked;
        std::set<std::string> serverPresentIds;
        std::set<std::string> hiddenIds;
        int unlockedExistingCount = 0;
        int injectedCount = 0;

        void* poolItem = nullptr;
        for (auto item : Items(activitiesList)) {
            if (!item) continue;
            const auto id = Text(item, "get_PhotoActivityId");
            if (id.empty()) continue;
            serverPresentIds.insert(id);
            if (id == "photo_activity-pool") poolItem = item;
            const bool unlocked = Get<bool>(item, "get_IsUnlocked");
            if (unlocked) {
                auto master = Find("get_PhotoActivityMaster", id);
                const int type = master ? Get<int>(master, "get_Type") : 0;
                if (master && type != 0) {
                    ServerPhotoActivityInfo info;
                    info.id = id;
                    info.stageId = Text(master, "get_StageId");
                    info.motionSetId = Text(master, "get_PhotoShootingMotionSetId");
                    info.forceCostumeTypeId = Text(master, "get_ForceCostumeTypeId");
                    for (const auto& ct : Strings(Get(master, "get_CostumeTypeIds"))) {
                        if (!ct.empty()) info.costumeTypeIds.insert(ct);
                    }
                    info.actionType = type;
                    info.spotCount = CountPhotoActivitySpots(master);
                    info.order = Get<int>(master, "get_Order");
                    info.isPermanent = Text(master, "get_ViewConditionId").empty();
                    for (const auto& ng : Strings(Field(master, "impossibleShootingCharacterIds_"))) {
                        if (!ng.empty()) info.impossibleCharacterIds.insert(ng);
                    }
                    realUnlocked.push_back(std::move(info));
                }
            } else if (Config::unlockAllPhotoActivity) {
                if (Set<bool>(item, "set_IsUnlocked", true)) {
                    hiddenIds.insert(id);
                    ++unlockedExistingCount;
                }
            }
        }

        if (Config::unlockAllPhotoActivity) {
            const bool hasPoolMikuMaster = Find("get_PhotoActivityMaster", "photo_activity-pool-miku") != nullptr;
            if (poolItem && hasPoolMikuMaster && !serverPresentIds.contains("photo_activity-pool-miku")) {
                if (SetText(poolItem, "set_PhotoActivityId", "photo_activity-pool-miku") &&
                    Set<bool>(poolItem, "set_IsUnlocked", true)) {
                    serverPresentIds.insert("photo_activity-pool-miku");
                    hiddenIds.insert("photo_activity-pool-miku");
                }
            }

            auto master = Master("get_PhotoActivityMaster");
            auto getAllMethod = MethodOf(master, "GetAllWithSortByKey", 1);
            static auto apiPhotoActivityClass = Il2cppUtils::GetClass(
                "Assembly-CSharp.dll", "Solis.Common.Proto.Api", "PhotoActivity");
            if (master && getAllMethod && apiPhotoActivityClass) {
                auto allList = reinterpret_cast<void* (*)(void*, int, const Method*)>(
                    getAllMethod->methodPointer)(master, 0, getAllMethod);
                Il2cppUtils::Tools::CSListEditor<void*> editor(activitiesList);
                for (auto masterAct : Items(allList)) {
                    if (!masterAct) continue;
                    const auto id = Text(masterAct, "get_Id");
                    if (id.empty() || serverPresentIds.contains(id)) continue;
                    if (id == "photo_activity-pool" && hasPoolMikuMaster) continue;
                    const int type = Get<int>(masterAct, "get_Type");
                    if (type == 0) continue;
                    if (!Get(masterAct, "get_Stage")) continue;
                    if (CountPhotoActivitySpots(masterAct) <= 0) continue;

                    auto entry = apiPhotoActivityClass->New<void*>();
                    if (!entry) continue;
                    if (auto ctor = MethodOf(entry, ".ctor", 0)) {
                        reinterpret_cast<void (*)(void*, const Method*)>(ctor->methodPointer)(entry, ctor);
                    }
                    if (!SetText(entry, "set_PhotoActivityId", id) ||
                        !Set<bool>(entry, "set_IsUnlocked", true)) {
                        continue;
                    }
                    editor.Add(entry);
                    serverPresentIds.insert(id);
                    hiddenIds.insert(id);
                    ++injectedCount;
                }
            }
        }

        std::vector<ServerPhotoExpressionInfo> realUnlockedExprs;
        std::set<std::string> serverPresentExprIds;
        std::set<std::string> hiddenExprIds;
        int unlockedExistingExprCount = 0;
        int injectedExprCount = 0;

        if (auto expressionsList = Get(response, "get_Expressions")) {
            for (auto item : Items(expressionsList)) {
                if (!item) continue;
                const auto id = Text(item, "get_PhotoExpressionId");
                if (id.empty()) continue;
                serverPresentExprIds.insert(id);
                const bool unlocked = Get<bool>(item, "get_IsUnlocked");
                if (unlocked) {
                    auto master = Find("get_PhotoExpressionMaster", id);
                    if (master && Get(master, "get_Stage")) {
                        ServerPhotoExpressionInfo info;
                        info.id = id;
                        info.stageId = Text(master, "get_StageId");
                        info.forceCostumeTypeId = Text(master, "get_ForceCostumeTypeId");
                        for (const auto& ct : Strings(Get(master, "get_CostumeTypeIds"))) {
                            if (!ct.empty()) info.costumeTypeIds.insert(ct);
                        }
                        for (int amt : Items<int>(Field(master, "characterAmountArray_"))) {
                            if (amt > 0) info.characterAmounts.insert(amt);
                        }
                        if (MethodOf(master, "GetStagePositionList")) {
                            for (auto pos : Items(Get(master, "GetStagePositionList"))) {
                                if (!pos) continue;
                                info.stagePositions.emplace_back(
                                    Get<int>(pos, "get_Number"),
                                    Get<int>(pos, "get_PossiblePhotoPoseType"));
                            }
                        }
                        info.order = Get<int>(master, "get_Order");
                        info.isPermanent = Text(master, "get_ViewConditionId").empty();
                        if (!info.stagePositions.empty()) {
                            realUnlockedExprs.push_back(std::move(info));
                        }
                    }
                } else if (Config::unlockAllPhotoActivity) {
                    if (Set<bool>(item, "set_IsUnlocked", true)) {
                        hiddenExprIds.insert(id);
                        ++unlockedExistingExprCount;
                    }
                }
            }

            if (Config::unlockAllPhotoActivity) {
                auto exprMaster = Master("get_PhotoExpressionMaster");
                auto getAllExprMethod = MethodOf(exprMaster, "GetAllWithSortByKey", 1);
                static auto apiPhotoExprClass = Il2cppUtils::GetClass(
                    "Assembly-CSharp.dll", "Solis.Common.Proto.Api", "PhotoExpression");
                if (exprMaster && getAllExprMethod && apiPhotoExprClass) {
                    auto allList = reinterpret_cast<void* (*)(void*, int, const Method*)>(
                        getAllExprMethod->methodPointer)(exprMaster, 0, getAllExprMethod);
                    Il2cppUtils::Tools::CSListEditor<void*> editor(expressionsList);
                    for (auto masterExpr : Items(allList)) {
                        if (!masterExpr) continue;
                        const auto id = Text(masterExpr, "get_Id");
                        if (id.empty() || serverPresentExprIds.contains(id)) continue;
                        if (!Get(masterExpr, "get_Stage")) continue;
                        if (!MethodOf(masterExpr, "GetStagePositionList") ||
                            Items(Get(masterExpr, "GetStagePositionList")).empty()) {
                            continue;
                        }
                        auto entry = apiPhotoExprClass->New<void*>();
                        if (!entry) continue;
                        if (auto ctor = MethodOf(entry, ".ctor", 0)) {
                            reinterpret_cast<void (*)(void*, const Method*)>(ctor->methodPointer)(entry, ctor);
                        }
                        if (!SetText(entry, "set_PhotoExpressionId", id) ||
                            !Set<bool>(entry, "set_IsUnlocked", true)) {
                            continue;
                        }
                        editor.Add(entry);
                        serverPresentExprIds.insert(id);
                        hiddenExprIds.insert(id);
                        ++injectedExprCount;
                    }
                }
            }
        }

        {
            std::lock_guard lock(photoActivityMutex);
            serverUnlockedPhotoActivities = std::move(realUnlocked);
            unlockedHiddenPhotoActivityIds = std::move(hiddenIds);
            serverUnlockedPhotoExpressions = std::move(realUnlockedExprs);
            unlockedHiddenPhotoExpressionIds = std::move(hiddenExprIds);
        }

        if (Config::dbgMode) {
            Log::InfoFmt("PhotoRequests: PhotoListShooting captured activities(real=%zu force=%d inj=%d) expressions(real=%zu force=%d inj=%d)",
                         serverUnlockedPhotoActivities.size(), unlockedExistingCount, injectedCount,
                         serverUnlockedPhotoExpressions.size(), unlockedExistingExprCount, injectedExprCount);
        }
    }

    bool IsUnlockedHiddenPhotoActivity(const std::string& activityId) {
        if (!Config::unlockAllPhotoActivity || activityId.empty()) return false;
        std::lock_guard lock(photoActivityMutex);
        return unlockedHiddenPhotoActivityIds.contains(activityId);
    }

    bool IsUnlockedHiddenPhotoExpression(const std::string& expressionId) {
        if (!Config::unlockAllPhotoActivity || expressionId.empty()) return false;
        std::lock_guard lock(photoActivityMutex);
        return unlockedHiddenPhotoExpressionIds.contains(expressionId);
    }

    void SetValidators(CostumeValidator costume, HairValidator hair) {
        validateCostume = costume;
        validateHair = hair;
        if (Config::dbgMode) {
            Log::Info("PhotoRequests: native revision=fast-paths-v9-deck-live");
        }
    }

    void SetCostumeRoomCharacter(const std::string& characterId) {
        if (characterId.empty()) return;
        std::lock_guard lock(costumeRoomMutex);
        activeCostumeRoomCharacterId = characterId;
    }

    void* FindOwnedPhotoEntryOutfit(const std::string& characterId, void* selectedOutfit, void* costumeSpecifier) {
        if (characterId.empty() || !selectedOutfit) return nullptr;
        const auto selectedCostumeId = Text(selectedOutfit, "get_CostumeId");
        const auto selectedHairId = Text(selectedOutfit, "get_HairId");
        Inventory owned;
        {
            std::lock_guard lock(inventoryMutex);
            if (!inventory.ready) return nullptr;
            owned = inventory;
        }
        if (!owned.actors.contains(characterId)) return nullptr;

        const auto preferredPoseTypes = CollectExpressionPoseTypes(costumeSpecifier);
        if (owned.costumes.contains(selectedCostumeId) && owned.hairs.contains(selectedHairId) &&
            CostumeAllowed(Get(selectedOutfit, "get_Costume"), costumeSpecifier, characterId) &&
            HairAllowed(Get(selectedOutfit, "get_Hair"), characterId, selectedCostumeId) &&
            OutfitSupportsPoseTypes(Get(selectedOutfit, "get_Costume"), Get(selectedOutfit, "get_Hair"), preferredPoseTypes)) {
            return nullptr;
        }

        static auto actorClass = Il2cppUtils::GetClass("Assembly-CSharp.dll", "Solis.Common.Data", "ActorCostume");
        if (!actorClass) return nullptr;

        std::string costumeId, hairId;
        if (FindOwnedOutfitPair(owned, characterId, selectedCostumeId, selectedHairId, costumeSpecifier,
                                costumeId, hairId, nullptr, preferredPoseTypes, /*requirePoseTypes=*/false)) {
            if (costumeId == selectedCostumeId && hairId == selectedHairId) {
                return nullptr;
            }
            auto costumeMaster = Find("get_CostumeMaster", costumeId);
            auto hairMaster = Find("get_HairMaster", hairId);
            auto actor = actorClass->New<void*>();
            auto ctor = MethodOf(actor, ".ctor", 2);
            if (!actor || !ctor) return nullptr;
            reinterpret_cast<void (*)(void*, void*, void*, const Method*)>(ctor->methodPointer)(
                actor, costumeMaster, hairMaster, ctor);
            if (Text(actor, "get_CostumeId") == costumeId && Text(actor, "get_HairId") == hairId) {
                if (Config::dbgMode) {
                    Log::InfoFmt("PhotoEntry: character=%s selected=(%s,%s) -> owned=(%s,%s)",
                                 characterId.c_str(), selectedCostumeId.c_str(), selectedHairId.c_str(),
                                 costumeId.c_str(), hairId.c_str());
                }
                return actor;
            }
        }
        if (costumeSpecifier) {
            if (auto forceActor = BuildForceActorCostume(characterId, costumeSpecifier)) {
                const auto forceCostumeId = Text(forceActor, "get_CostumeId");
                const auto forceHairId = Text(forceActor, "get_HairId");
                if (forceCostumeId == selectedCostumeId && forceHairId == selectedHairId) {
                    return nullptr;
                }
                if (Config::dbgMode) {
                    Log::InfoFmt("PhotoEntry: character=%s selected=(%s,%s) -> force=(%s,%s)",
                                 characterId.c_str(), selectedCostumeId.c_str(), selectedHairId.c_str(),
                                 forceCostumeId.c_str(), forceHairId.c_str());
                }
                return forceActor;
            }
        }
        // ActorCostume has no character of its own: the create request derives character ids from the costume's
        // owner. If nothing this character owns fits the scene (e.g. Miku at the hot spring), a borrowed costume
        // would turn them into its owner, so enter with any owned outfit and let Prepare() pick a valid scene.
        const auto selectedOwner = Text(Get(selectedOutfit, "get_Costume"), "get_CharacterId");
        if (costumeSpecifier && selectedOwner != characterId &&
            FindOwnedOutfitPair(owned, characterId, selectedCostumeId, selectedHairId, nullptr, costumeId, hairId)) {
            auto actor = actorClass->New<void*>();
            auto ctor = MethodOf(actor, ".ctor", 2);
            if (!actor || !ctor) return nullptr;
            reinterpret_cast<void (*)(void*, void*, void*, const Method*)>(ctor->methodPointer)(
                actor, Find("get_CostumeMaster", costumeId), Find("get_HairMaster", hairId), ctor);
            if (Text(actor, "get_CostumeId") == costumeId && Text(actor, "get_HairId") == hairId) {
                if (Config::dbgMode) {
                    Log::InfoFmt("PhotoEntry: character=%s selected=(%s,%s) -> owned outside scene rules=(%s,%s)",
                                 characterId.c_str(), selectedCostumeId.c_str(), selectedHairId.c_str(),
                                 costumeId.c_str(), hairId.c_str());
                }
                return actor;
            }
        }
        if (Config::dbgMode) {
            Log::InfoFmt("PhotoEntry: no owned/force candidate for character=%s selected=(%s,%s)",
                         characterId.c_str(), selectedCostumeId.c_str(), selectedHairId.c_str());
        }
        return nullptr;
    }

    PreparedRequest::PreparedRequest(void* original) : request_(original) {}
    PreparedRequest::PreparedRequest(void* request, uint32_t handle) : request_(request), handle_(handle) {}
    PreparedRequest::PreparedRequest(PreparedRequest&& other) noexcept
        : request_(other.request_), handle_(std::exchange(other.handle_, 0)) {}
    PreparedRequest::~PreparedRequest() {
        if (handle_) UnityResolve::Invoke<void>("il2cpp_gchandle_free", handle_);
    }
    void* PreparedRequest::get() const {
        return handle_ ? UnityResolve::Invoke<void*>("il2cpp_gchandle_get_target", handle_) : request_;
    }

    PreparedRequest Prepare(void* request) {
        if (!request || (!Config::unlockAllLiveCostume && !Config::unlockAllPhotoPose && !Config::unlockAllPhotoActivity)) {
            return PreparedRequest(request);
        }
        const std::string name = Il2cppUtils::get_class_from_instance(request)->name;
        const bool costume = name.starts_with("Costume");
        if (costume && !Config::unlockAllLiveCostume) return PreparedRequest(request);
        const bool activity = name.starts_with("ActivityStart");
        if (activity && !Config::unlockAllLiveCostume) return PreparedRequest(request);
        const bool deck = IsDeckRequestName(name);
        if (deck && !Config::unlockAllLiveCostume) return PreparedRequest(request);

        const bool isSchedulePhotoReq =
            name == "PhotoCheckShootingRequest" || name == "PhotoCreateShootingsRequest";
        const auto reqActivityId = isSchedulePhotoReq ? Text(request, "get_PhotoActivityId") : "";
        const bool needsHiddenActivityFallback =
            Config::unlockAllPhotoActivity && isSchedulePhotoReq && !reqActivityId.empty() &&
            (IsUnlockedHiddenPhotoActivity(reqActivityId) ||
             HasNgCharacterForPhotoActivity(reqActivityId, Strings(Get(request, "get_CharacterIds"))));

        const bool isExpressionPhotoReq =
            name == "PhotoCheckExpressionShootingRequest" || name == "PhotoCreateExpressionShootingsRequest";
        const auto reqExpressionId = isExpressionPhotoReq ? Text(request, "get_PhotoExpressionId") : "";
        const bool needsHiddenExpressionFallback =
            Config::unlockAllPhotoActivity && isExpressionPhotoReq && !reqExpressionId.empty() &&
            IsUnlockedHiddenPhotoExpression(reqExpressionId);

        if (!needsHiddenActivityFallback && !needsHiddenExpressionFallback &&
            !Config::unlockAllLiveCostume && !Config::unlockAllPhotoPose) {
            return PreparedRequest(request);
        }

        Inventory owned;
        { std::lock_guard lock(inventoryMutex); owned = inventory; }
        if (!owned.ready) {
            Log::ErrorFmt("PhotoRequests: %s unchanged, server inventory unavailable", name.c_str());
            return PreparedRequest(request);
        }
        if (costume) {
            return PrepareCostumeRequest(request, name, owned);
        }
        if (activity) {
            return PrepareActivityStart(request, name, owned);
        }
        if (deck) {
            return PrepareDeckRequest(request, name, owned);
        }
        if (needsHiddenActivityFallback) {
            return PreparePhotoActivityFallback(request, name, owned);
        }
        if (needsHiddenExpressionFallback) {
            if (name == "PhotoCheckExpressionShootingRequest") {
                return PrepareCheckExpressionFallback(request, owned);
            }
            return PrepareCreateExpressionFallback(request, owned);
        }
        if (name == "PhotoCreateExpressionShootingsRequest") {
            return PrepareExpressionPoseRequest(request, owned);
        }
        if (IsPhotoRequestName(name)) {
            if (ArePhotoRequestActorsOwnedValid(request, name, owned)) {
                if (Config::dbgMode) {
                    Log::InfoFmt("PhotoRequests: %s forwarded original (server-owned entry valid)", name.c_str());
                }
                return PreparedRequest(request);
            }
            return PreparePhotoActorsFallback(request, name, owned);
        }
        return PreparedRequest(request);
    }
}
