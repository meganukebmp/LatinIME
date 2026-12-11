// SPDX-License-Identifier: Apache-2.0

#include <algorithm>
#include <cmath>
#include <limits>

#include "suggest/core/dictionary/dictionary.h"
#include "suggest/core/dicnode/dic_node.h"
#include "suggest/core/dicnode/dic_node_utils.h"
#include "suggest/core/layout/geometry_utils.h"
#include "suggest/core/layout/proximity_info.h"
#include "suggest/core/policy/scoring.h"
#include "suggest/core/policy/suggest_policy.h"
#include "suggest/core/policy/traversal.h"
#include "suggest/core/policy/weighting.h"
#include "suggest/core/result/suggestion_results.h"
#include "suggest/core/session/dic_traverse_session.h"
#include "suggest/core/suggest_options.h"
#include "suggest/policyimpl/gesture/gesture_suggest_policy_factory.h"
#include "utils/char_utils.h"

namespace latinime {
namespace {

constexpr float kNoMatch = MAX_VALUE_FOR_WEIGHTING;

class GlideTraversal final : public Traversal {
 public:
    // AOSP uses this value to select gesture preprocessing even with one active pointer.
    int getMaxPointerCount() const override { return MAX_POINTER_COUNT_G; }
    bool allowsErrorCorrections(const DicNode *node) const override {
        return node->getNormalizedCompoundDistance() < 0.5f;
    }
    bool isOmission(const DicTraverseSession *, const DicNode *parent, const DicNode *child,
            bool allowsCorrections) const override {
        return allowsCorrections && !parent->isRoot() && !child->canBeIntentionalOmission();
    }
    bool isSpaceSubstitutionTerminal(const DicTraverseSession *, const DicNode *) const override {
        return false;
    }
    bool isSpaceOmissionTerminal(const DicTraverseSession *session,
            const DicNode *node) const override {
        return node->isTerminalDicNode() && session->getSuggestOptions()->enableSpaceAwareGesture();
    }
    bool shouldDepthLevelCache(const DicTraverseSession *) const override { return false; }
    bool shouldNodeLevelCache(const DicTraverseSession *session, const DicNode *node) const override {
        if (node->isCached()) return false;
        for (int id = 0; id < MAX_POINTER_COUNT_G; ++id) {
            const auto &path = *session->getProximityInfoState(id);
            const int index = node->getInputIndex(id);
            if (index >= 0 && index < path.size() && path.getLengthCache(path.size() - 1)
                    - session->getProximityInfo()->getKeyboardHypotenuse()
                    <= path.getLengthCache(index)) return true;
        }
        return false;
    }
    bool canDoLookAheadCorrection(const DicTraverseSession *, const DicNode *) const override {
        return false;
    }
    ProximityType getProximityType(const DicTraverseSession *session, const DicNode *parent,
            const DicNode *child) const override {
        if (child->canBeIntentionalOmission()
                || session->getProximityInfo()->getKeyIndexOf(child->getNodeCodePoint())
                        == NOT_AN_INDEX) return MATCH_CHAR;
        return session->getProximityTypeG(parent, child->getNodeCodePoint());
    }
    bool needsToTraverseAllUserInput() const override { return false; }
    float getMaxSpatialDistance() const override { return 1e6f; }
    int getDefaultExpandDicNodeSize() const override { return 0; }
    int getMaxCacheSize(int, float localeWeight) const override {
        return localeWeight < 0.99f ? 40 : 100;
    }
    int getTerminalCacheSize() const override { return 100; }
    bool isPossibleOmissionChildNode(const DicTraverseSession *session, const DicNode *,
            const DicNode *child) const override {
        if (!(child->getNormalizedCompoundDistance() <= 0.7f)) return false;
        const float margin = 0.2f * session->getProximityInfo()->getKeyboardHypotenuse();
        for (int id = 0; id < MAX_POINTER_COUNT_G; ++id) {
            const auto &path = *session->getProximityInfoState(id);
            if (!path.isUsed()) continue;
            const int index = child->getInputIndex(id);
            if (index < 0 || index >= path.size()
                    || path.getLengthCache(index) >= path.getLengthCache(path.size() - 1) - margin) {
                return false;
            }
        }
        return true;
    }
    bool isGoodToTraverseNextWord(const DicNode *node, int probability) const override {
        if (probability < 40) return false;
        const int depth = node->getNodeCodePointCount();
        const int first = node->getOutputWordBuf()[node->getTotalNodeCodePointCount() - depth];
        return depth >= 4 || first < 'A' || first > 'Z' || probability >= 120;
    }
};

class GlideWeighting final : public Weighting {
    static int align(const ProximityInfoState &path, const ProximityInfo &keyboard, int index,
            int key, int prev, float &match, float &throughEnd) {
        const int last = path.size() - 1;
        const float span = 2.5f * keyboard.getMostCommonKeyWidth();
        const bool hasPrev = prev != NOT_AN_INDEX;
        const bool reuseLast = index >= last;
        const int start = reuseLast ? last : index + hasPrev;
        const int origin = path.getLengthCache(start);
        const float keyDistance = hasPrev ? keyboard.getKeyKeyDistanceG(prev, key) : 0.0f;
        const float keyDirection = hasPrev ? GeometryUtils::getAngle(
                keyboard.getKeyCenterXOfKeyIdG(prev, -1, true),
                keyboard.getKeyCenterYOfKeyIdG(prev, -1, true),
                keyboard.getKeyCenterXOfKeyIdG(key, -1, true),
                keyboard.getKeyCenterYOfKeyIdG(key, -1, true)) : 0.0f;
        bool usePreviousDirection = hasPrev && start > 1;
        const float previousDirection = usePreviousDirection ? path.getDirection(start - 2) : 0.0f;

        int bestIndex = NOT_AN_INDEX;
        match = throughEnd = kNoMatch;
        float skipped = reuseLast ? 0.5f : 0.0f, angularCost = 0.0f;
        for (int j = start; j <= last; ++j) {
            const float length = path.getLengthCache(j) - origin;
            if (length > span + 1.5f * keyDistance
                    || !path.isKeyInSerchKeysAfterIndex(j, key)) {
                throughEnd = kNoMatch;
                break;
            }
            if (j > 0) {
                const float segment = (path.getLengthCache(j) - path.getLengthCache(j - 1)) / span;
                const float direction = path.getDirection(j - 1);
                float turn = GeometryUtils::getAngleDiff(direction, keyDirection) * segment;
                if (usePreviousDirection) {
                    const float prior = GeometryUtils::getAngleDiff(direction, previousDirection)
                            * segment * 0.5f;
                    if (prior < turn) turn = prior;
                    else usePreviousDirection = false;
                }
                angularCost += turn * turn;
            }
            const float overrun = std::max(0.0f, length - keyDistance) / span;
            const float geometry = 3.2f * angularCost + overrun * overrun;
            const float candidate = path.getProbability(j, key) + skipped + geometry;
            // Round the skip penalty before adding it to either running cost.
            const float skip = path.getProbability(j, NOT_AN_INDEX) + geometry;
            if (candidate < throughEnd) {
                match = throughEnd = candidate;
                bestIndex = j;
            } else {
                throughEnd += skip;
            }
            skipped += skip;
        }
        return bestIndex;
    }

    static int findRepeatEnd(const ProximityInfoState &path, const ProximityInfo &keyboard,
            int index, int key, float &match) {
        const float radius = 0.1296f * keyboard.getNormalizedSquaredMostCommonKeyHypotenuse();
        float furthest = 0.0f, skipped = 0.0f;
        bool returning = false;
        int end = index;
        for (int j = index + 1; j < path.size(); ++j) {
            if (!returning) {
                const float dx = static_cast<float>(path.getInputX(j)) - path.getInputX(index);
                const float dy = static_cast<float>(path.getInputY(j)) - path.getInputY(index);
                const float distance = dx * dx + dy * dy;
                returning = distance < furthest;
                furthest = std::max(furthest, distance);
            }
            const float distanceToKey = path.getPointToKeyByIdLength(j, key);
            if (distanceToKey > radius) break;
            if (returning && distanceToKey < 0.2f) {
                end = j;
                match = skipped + path.getProbability(j, key);
            }
            skipped += path.getProbability(j, NOT_AN_INDEX);
        }
        return end;
    }

    float getMatchedCost(const DicTraverseSession *session, const DicNode *node,
            DicNode_InputStateG *state) const override {
        float best = kNoMatch;
        // The first letter must start on pointer 0, even when pointer 1 is closer.
        const int limit = node->isFirstLetter() && !node->hasMultipleWords()
                ? 1 : MAX_POINTER_COUNT_G;
        for (int id = 0; id < limit; ++id) {
            if (!session->getProximityInfoState(id)->isUsed()) continue;
            DicNode_InputStateG candidate;
            const float cost = matchPointer(session, node, id, &candidate);
            if (cost < best) {
                best = cost;
                *state = candidate;
            }
        }
        const int codePoint = node->getNodeCodePoint();
        return best + (codePoint != CharUtils::toBaseLowerCase(codePoint)
                && !node->isFirstLetter() ? 0.3f : 0.0f);
    }

    static float matchPointer(const DicTraverseSession *session, const DicNode *node, int id,
            DicNode_InputStateG *state) {
        const auto &path = *session->getProximityInfoState(id);
        const auto &keyboard = *session->getProximityInfo();
        const int codePoint = node->getNodeCodePoint();
        const int letter = CharUtils::toBaseLowerCase(codePoint);
        const int key = keyboard.getKeyIndexOf(letter);
        const int prevCodePoint = node->getPrevCodePointG(id);
        const int prev = keyboard.getKeyIndexOf(prevCodePoint);
        const int last = path.size() - 1;
        const int index = node->getInputIndex(id);
        if (index < 0 || last < 0
                || last > std::numeric_limits<int16_t>::max() || keyboard.getMostCommonKeyWidth() <= 0) {
            return kNoMatch;
        }
        state->mPointerId = id;
        if (node->canBeIntentionalOmission()) {
            state->mNeedsToUpdateInputStateG = true;
            state->mInputIndex = index;
            state->mPrevCodePoint = prevCodePoint;
            state->mRawLength = node->getRawLength() / node->getTotalNodeCodePointCount();
            float cost = 0.0f;
            float throughEnd = node->getTerminalDiffCostG(id);
            if (key != NOT_AN_INDEX) {
                cost = 0.01f;
                float match, alignedEnd;
                const int best = align(path, keyboard, index, key, prev, match, alignedEnd);
                const int aligned = best == NOT_AN_INDEX ? last : best;
                if (std::sqrt(path.getPointToKeyByIdLength(aligned, key)) < 1.0f) {
                    state->mInputIndex = aligned;
                    state->mPrevCodePoint = letter;
                    throughEnd = alignedEnd;
                }
            }
            state->mTerminalDiffCost = throughEnd - cost;
            return cost;
        }
        if (key == NOT_AN_INDEX) return kNoMatch;

        int bestIndex, matchedCodePoint = letter, distanceCodePoint = letter;
        float match = 0.0f, throughEnd;
        if (letter == CharUtils::toBaseLowerCase(prevCodePoint) && index <= last) {
            const int repeatKey = keyboard.getKeyIndexOf(codePoint);
            bestIndex = repeatKey == NOT_AN_INDEX ? index
                    : findRepeatEnd(path, keyboard, index, repeatKey, match);
            matchedCodePoint = prevCodePoint;
            state->mDoubleLetterLevel = path.getDoubleLetterLevel(bestIndex);
            if (bestIndex == index) {
                throughEnd = node->getTerminalDiffCostG(id);
                match = state->mDoubleLetterLevel == NOT_A_DOUBLE_LETTER ? 0.01f : 0.0f;
            } else if (bestIndex == last) {
                throughEnd = match;
            } else {
                float nextMatch, nextEnd;
                align(path, keyboard, bestIndex, repeatKey, prev, nextMatch, nextEnd);
                throughEnd = nextMatch + nextEnd;
            }
        } else {
            bestIndex = align(path, keyboard, index, key, prev, match, throughEnd);
            const int accentKey = keyboard.getKeyIndexOf(codePoint);
            if (accentKey != NOT_AN_INDEX && accentKey != key) {
                float accentMatch, accentThroughEnd;
                const int accentIndex = align(path, keyboard, index, accentKey, prev,
                        accentMatch, accentThroughEnd);
                if (accentMatch < match) {
                    bestIndex = accentIndex;
                    match = accentMatch;
                    throughEnd = accentThroughEnd;
                    matchedCodePoint = codePoint;
                    distanceCodePoint = codePoint;
                }
            }
        }
        if (bestIndex == NOT_AN_INDEX || match >= kNoMatch) return kNoMatch;
        state->mNeedsToUpdateInputStateG = true;
        state->mInputIndex = bestIndex;
        state->mPrevCodePoint = matchedCodePoint;
        state->mTerminalDiffCost = throughEnd - match;
        state->mRawLength = std::sqrt(path.getPointToKeyLength(bestIndex, distanceCodePoint));
        return match;
    }

    float getTerminalSpatialCost(const DicTraverseSession *session, const DicNode *node) const override {
        float cost = 0.0f;
        for (int id = 0; id < MAX_POINTER_COUNT_G; ++id) {
            if (session->getProximityInfoState(id)->isUsed()) cost += node->getTerminalDiffCostG(id);
        }
        return cost;
    }
    float getTerminalLanguageCost(const DicTraverseSession *, const DicNode *,
            float improbability) const override { return 2.9f * improbability; }
    bool needsToNormalizeCompoundDistance() const override { return true; }
    ErrorTypeUtils::ErrorType getErrorType(CorrectionType type, const DicTraverseSession *,
            const DicNode *, const DicNode *) const override {
        if (type == CT_MATCH) return ErrorTypeUtils::PROXIMITY_CORRECTION;
        if (type == CT_OMISSION) return ErrorTypeUtils::EDIT_CORRECTION;
        if (type == CT_NEW_WORD_SPACE_OMISSION) return ErrorTypeUtils::NEW_WORD;
        return ErrorTypeUtils::NOT_AN_ERROR;
    }

    float getOmissionCost(const DicNode *, const DicNode *) const override { return 6.0f; }
    bool isProximityDicNode(const DicTraverseSession *, const DicNode *) const override { return false; }
    float getTranspositionCost(const DicTraverseSession *, const DicNode *,
            const DicNode *) const override { return kNoMatch; }
    float getInsertionCost(const DicTraverseSession *, const DicNode *,
            const DicNode *) const override { return kNoMatch; }
    float getSpaceOmissionCost(const DicTraverseSession *session, const DicNode *node,
            DicNode_InputStateG *state) const override {
        const auto &keyboard = *session->getProximityInfo();
        const int key = keyboard.getKeyIndexOf(' ');
        if (key == NOT_AN_INDEX || keyboard.getMostCommonKeyWidth() <= 0) return kNoMatch;
        float bestCost = kNoMatch;
        for (int id = 0; id < MAX_POINTER_COUNT_G; ++id) {
            const auto &path = *session->getProximityInfoState(id);
            const int index = node->getInputIndex(id);
            if (!path.isUsed() || index < 0
                    || path.size() - 1 > std::numeric_limits<int16_t>::max()) continue;
            const int prev = keyboard.getKeyIndexOf(node->getPrevCodePointG(id));
            float match, throughEnd;
            const int best = align(path, keyboard, index, key, prev, match, throughEnd);
            if (best == NOT_AN_INDEX || !(match < bestCost)) continue;
            const float distance = path.getPointToKeyLength(best, ' ');
            if (!(distance <= 0.5f)) continue;
            bestCost = match;
            state->mNeedsToUpdateInputStateG = true;
            state->mPointerId = id;
            state->mInputIndex = best;
            state->mPrevCodePoint = ' ';
            state->mTerminalDiffCost = throughEnd - match;
            state->mRawLength = std::sqrt(distance);
        }
        return 5.0f * session->getMultiWordCostMultiplier() + bestCost;
    }
    float getNewWordBigramLanguageCost(const DicTraverseSession *session, const DicNode *parent,
            MultiBigramMap *bigrams) const override {
        return 2.9f * DicNodeUtils::getBigramNodeImprobability(
                session->getDictionaryStructurePolicy(), parent, bigrams);
    }
    float getCompletionCost(const DicTraverseSession *, const DicNode *) const override { return kNoMatch; }
    float getTerminalInsertionCost(const DicTraverseSession *, const DicNode *) const override {
        return kNoMatch;
    }
    float getAdditionalProximityCost() const override { return kNoMatch; }
    float getSubstitutionCost() const override { return kNoMatch; }
    float getSpaceSubstitutionCost(const DicTraverseSession *, const DicNode *) const override {
        return kNoMatch;
    }
};

class GlideScoring final : public Scoring {
 public:
    explicit GlideScoring(const GlideWeighting &weighting) : mWeighting(weighting) {}

 private:
    static int toScore(float score) {
        if (score >= static_cast<float>(std::numeric_limits<int>::max())) {
#if defined(__x86_64__)
            // The original uses CVTTSS2SI, whose overflow result is INT_MIN.
            return std::numeric_limits<int>::min();
#else
            return std::numeric_limits<int>::max();
#endif
        }
        if (!(score > static_cast<float>(std::numeric_limits<int>::min()))) {
            return std::numeric_limits<int>::min();
        }
        return static_cast<int>(score);
    }
    int calculateFinalScore(float distance, int, ErrorTypeUtils::ErrorType, bool, bool,
            bool) const override {
        return toScore((100.0f - distance) * 1e6f);
    }
    void getMostProbableString(const DicTraverseSession *session, float weight,
            SuggestionResults *results) const override {
        if (results->getSuggestionCount() < 4 || !session->isOnlyOnePointerUsed(nullptr)) return;
        int word[MAX_WORD_LENGTH];
        session->getProximityInfoState(0)->getMostProbableString(word);
        const int length = std::find(word, word + MAX_WORD_LENGTH, 0) - word;
        if (length == 0 || length >= 9) return;

        // Score the path-derived string without requiring trie membership.
        DicNode node;
        node.initAsRoot(NOT_A_DICT_POS, session->getPrevWordIds());
        for (int i = 0; i < length; ++i) {
            DicNode child;
            child.initAsChild(&node, NOT_A_DICT_POS, NOT_A_WORD_ID,
                    CodePointArrayView::singleElementView(&word[i]));
            const CorrectionType type = child.isCompletion(session->getInputSize())
                    ? CT_COMPLETION : CT_MATCH;
            Weighting::addCostAndForwardInputIndex(&mWeighting, type, session, nullptr, &child,
                    nullptr);
            node.initByCopy(&child);
        }
        const float spatial = node.getSpatialDistanceForScoring() + node.getTerminalDiffCostG(0);
        const int score = toScore((100.0f + (1.5f * spatial - 1.5f * weight)) * 1e6f);
        int sorted[MAX_RESULTS];
        results->getSortedScores(sorted);
        const int fourth = sorted[3];
        results->addSuggestion(word, length, std::min(score, fourth > S_INT_MIN ? fourth - 1 : fourth),
                Dictionary::KIND_OOV_CORRECTION, NOT_AN_INDEX, NOT_A_FIRST_WORD_CONFIDENCE);
    }
    static float gapCost(const ProximityInfo &keyboard, const int *keys, int i,
            const int *other, int j, int otherSize, float widthSquared) {
        if (keys[i] == NOT_AN_INDEX || (i > 0 && keys[i] == keys[i - 1])) return 0.001f;
        const int right = other[std::min(j + 1, otherSize - 1)];
        const auto x = [&](int key) { return static_cast<float>(
                keyboard.getKeyCenterXOfKeyIdG(key, NOT_A_COORDINATE, true)); };
        const auto y = [&](int key) { return static_cast<float>(
                keyboard.getKeyCenterYOfKeyIdG(key, NOT_A_COORDINATE, true)); };
        float cx = x(other[j]), cy = y(other[j]);
        const float dx = x(right) - cx, dy = y(right) - cy;
        const float squared = dy * dy + dx * dx;
        if (squared > 0.0f) {
            const float t = ((x(keys[i]) - cx) * dx + (y(keys[i]) - cy) * dy) / squared;
            if (t > 1.0f) {
                cx = x(right);
                cy = y(right);
            } else if (t >= 0.0f) {
                cx += dx * t;
                cy += dy * t;
            }
        }
        const float ex = x(keys[i]) - cx, ey = y(keys[i]) - cy;
        return std::clamp((ey * ey + ex * ex) / widthSquared, 0.001f, 100.0f);
    }

    static float keyboardEditDistance(const ProximityInfo &keyboard, const DicNode &first,
            const DicNode &second) {
        const int m = first.getTotalNodeCodePointCount(), n = second.getTotalNodeCodePointCount();
        const float width = keyboard.getMostCommonKeyWidth();
        if (m > MAX_WORD_LENGTH || n > MAX_WORD_LENGTH || width <= 0.0f) return 100.0f;
        int a[MAX_WORD_LENGTH], b[MAX_WORD_LENGTH];
        first.outputResult(a);
        second.outputResult(b);
        for (int i = 0; i < m; ++i) a[i] = keyboard.getKeyIndexOf(CharUtils::toBaseLowerCase(a[i]));
        for (int j = 0; j < n; ++j) b[j] = keyboard.getKeyIndexOf(CharUtils::toBaseLowerCase(b[j]));
        const float widthSquared = width * width;
        float row[MAX_WORD_LENGTH + 1];
        for (int j = 0; j <= n; ++j) row[j] = 100.0f * j;
        for (int i = 0; i < m; ++i) {
            float diagonal = row[0];
            row[0] = 100.0f * (i + 1);
            for (int j = 0; j < n; ++j) {
                const float above = row[j + 1];
                const float distance = keyboard.getKeyKeyDistanceG(a[i], b[j]);
                row[j + 1] = std::min({diagonal + distance * distance / widthSquared,
                        above + gapCost(keyboard, a, i, b, j, n, widthSquared),
                        row[j] + gapCost(keyboard, b, j, a, i, m, widthSquared)});
                diagonal = above;
            }
        }
        return row[n];
    }

    float getAdjustedWeightOfLangModelVsSpatialModel(DicTraverseSession *session,
            DicNode *terminals, int size) const override {
        if (size <= 0) return -1.0f;
        const auto &keyboard = *session->getProximityInfo();
        float length = 0.0f, alignmentError = 64.0f;
        for (int i = 0; i < MAX_POINTER_COUNT_G; ++i) {
            const auto &path = *session->getProximityInfoState(i);
            if (path.size() > 0) length += path.getLengthCache(path.size() - 1);
        }
        for (int i = 0; i < size; ++i) {
            alignmentError = std::min(alignmentError,
                    terminals[i].getRawLength() / terminals[i].getTotalNodeCodePointCount());
        }
        const float relativeLength = length / keyboard.getKeyboardHypotenuse();
        const float base = 2.9f * std::clamp(
                (relativeLength * 0.6f + 0x1.999998p-2f) * alignmentError * 8.0f, 1.2f, 2.8f);
        const auto &best = *std::min_element(terminals, terminals + size,
                [base](const DicNode &a, const DicNode &b) {
                    return a.getCompoundDistance(base) < b.getCompoundDistance(base);
                });
        constexpr float lowFactor = 0x1.999998p-3f;
        float weight = base;
        for (int i = 0; i < size; ++i) {
            const auto &other = terminals[i];
            if (&other == &best) continue;
            const auto betterAt = [&](float w) {
                return best.getCompoundDistance(w) < other.getCompoundDistance(w);
            };
            const bool better = betterAt(weight);
            if (better == betterAt(lowFactor * base)) continue;
            const float edits = keyboardEditDistance(keyboard, best, other);
            if (edits > 1.5f) continue;
            const float trial = (edits / 1.5f * 0.8f + lowFactor) * base;
            if (trial < weight && better != betterAt(trial)) weight = trial;
        }
        return std::max(0.4f * base, weight);
    }
    float getDoubleLetterDemotionDistanceCost(const DicNode *node) const override {
        switch (node->getDoubleLetterLevel()) {
            case A_STRONG_DOUBLE_LETTER: return 0.0f;
            case A_DOUBLE_LETTER: return 2.0f;
            default: return 3.5f;
        }
    }
    bool autoCorrectsToMultiWordSuggestionIfTop() const override { return false; }
    bool sameAsTyped(const DicTraverseSession *, const DicNode *) const override { return false; }

    const GlideWeighting &mWeighting;
};

class GlidePolicy final : public SuggestPolicy {
    const Traversal *getTraversal() const override { return &mTraversal; }
    const Scoring *getScoring() const override { return &mScoring; }
    const Weighting *getWeighting() const override { return &mWeighting; }

    GlideTraversal mTraversal;
    GlideWeighting mWeighting;
    GlideScoring mScoring{mWeighting};
};

struct InstallGlidePolicy {
    InstallGlidePolicy() {
        GestureSuggestPolicyFactory::setGestureSuggestPolicyFactoryMethod([]() -> const SuggestPolicy * {
            static const GlidePolicy policy;
            return &policy;
        });
    }
} installGlidePolicy;

} // namespace
} // namespace latinime
