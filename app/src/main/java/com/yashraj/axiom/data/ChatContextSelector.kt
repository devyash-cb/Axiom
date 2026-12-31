package com.yashraj.axiom.data

import com.yashraj.axiom.ai.PromptTurn

data class SelectedChatHistory(
    val turns: List<PromptTurn>,
    val includedPairs: Int,
    val reason: String
)

/**
 * Smart Context-Aware History Filter:
 * When a chat continues, decides whether prior turns are relevant to the new question
 * (using follow-up/coreference cues + keyword overlap) so unrelated history is excluded
 * instead of polluting the 1.7B model's context or wasting prefill time.
 */
object ChatContextSelector {

    private val followUpCues = setOf(
        "it", "this", "that", "these", "those", "they", "them", "its",
        "why", "how", "again", "more", "elaborate", "simplify", "example",
        "examples", "above", "previous", "earlier", "step", "steps", "wait",
        "confused", "meaning", "difference", "compare", "instead", "also",
        "continue", "next", "what about", "explain that", "explain this",
        "prove it", "derive it", "didn't get", "didnt get", "not clear"
    )

    private val stopWords = setOf(
        "the", "and", "for", "with", "from", "have", "are", "was", "were",
        "will", "can", "into", "about", "what", "when", "where", "which",
        "your", "their", "there", "been", "being", "than", "then", "some",
        "only", "over", "please", "tell", "give", "explain", "help", "does"
    )

    fun selectRelevantHistory(
        historyMessages: List<ChatMessage>,
        newQuestion: String,
        circledText: String = "",
        maxCharBudget: Int = 4800
    ): SelectedChatHistory {
        val completed = historyMessages.filter { !it.isStreaming && it.content.isNotBlank() }
        if (completed.isEmpty()) {
            return SelectedChatHistory(emptyList(), 0, "No prior turns")
        }

        // Group into (user, assistant) turn pairs (most recent up to 6 pairs)
        val pairs = mutableListOf<Pair<ChatMessage, ChatMessage?>>()
        var i = 0
        while (i < completed.size) {
            val m = completed[i]
            if (m.isUser) {
                val reply = if (i + 1 < completed.size && !completed[i + 1].isUser) completed[i + 1] else null
                pairs += m to reply
                i += if (reply != null) 2 else 1
            } else {
                i++
            }
        }
        if (pairs.isEmpty()) {
            return SelectedChatHistory(emptyList(), 0, "No prior user turns")
        }

        val qLower = newQuestion.lowercase().trim()
        val qTokens = tokenize("$newQuestion $circledText")
        val hasFollowUpCue = followUpCues.any { cue ->
            if (' ' in cue) cue in qLower
            else Regex("\\b${Regex.escape(cue)}\\b").containsMatchIn(qLower)
        } || qTokens.size <= 3

        val recentPairs = pairs.takeLast(5)
        val selectedIndices = mutableSetOf<Int>()

        // Always inspect the immediately preceding pair first
        val lastIdx = recentPairs.lastIndex
        val lastPair = recentPairs[lastIdx]
        val lastTokens = tokenize("${lastPair.first.content} ${lastPair.second?.content.orEmpty()}")
        val lastOverlap = jaccard(qTokens, lastTokens)

        if (hasFollowUpCue || lastOverlap >= 0.10) {
            selectedIndices += lastIdx
            // Also include earlier turns in the same thread if they share topic overlap
            for (idx in (lastIdx - 1) downTo 0) {
                val p = recentPairs[idx]
                val pTokens = tokenize("${p.first.content} ${p.second?.content.orEmpty()}")
                val ov = jaccard(qTokens, pTokens)
                val chainOv = jaccard(lastTokens, pTokens)
                if (ov >= 0.12 || (hasFollowUpCue && chainOv >= 0.15)) {
                    selectedIndices += idx
                }
            }
        } else {
            // Check if any older pair in the session specifically matches this question
            for (idx in recentPairs.indices) {
                val p = recentPairs[idx]
                val pTokens = tokenize("${p.first.content} ${p.second?.content.orEmpty()}")
                if (jaccard(qTokens, pTokens) >= 0.18) {
                    selectedIndices += idx
                }
            }
        }

        if (selectedIndices.isEmpty()) {
            return SelectedChatHistory(
                turns = emptyList(),
                includedPairs = 0,
                reason = "Excluded prior chat (new/unrelated question, overlap=${String.format("%.2f", lastOverlap)})"
            )
        }

        val ordered = selectedIndices.sorted()
        val turns = mutableListOf<PromptTurn>()
        var usedChars = 0
        var includedPairs = 0

        // Fill from newest to oldest within budget, then keep chronological order
        val chosenPairs = mutableListOf<Pair<ChatMessage, ChatMessage?>>()
        for (idx in ordered.reversed()) {
            val pair = recentPairs[idx]
            val userText = pair.first.content.take(900)
            val botText = pair.second?.content?.take(1400).orEmpty()
            val cost = userText.length + botText.length
            if (usedChars + cost > maxCharBudget && chosenPairs.isNotEmpty()) break
            chosenPairs.add(0, pair)
            usedChars += cost
            includedPairs++
        }

        for (pair in chosenPairs) {
            turns += PromptTurn("user", pair.first.content.take(900))
            val bot = pair.second?.content?.take(1400)
            if (!bot.isNullOrBlank()) {
                turns += PromptTurn("assistant", bot)
            }
        }

        val reason = "Included $includedPairs prior turn(s) (followUp=$hasFollowUpCue, overlap=${String.format("%.2f", lastOverlap)})"
        return SelectedChatHistory(turns, includedPairs, reason)
    }

    private fun tokenize(text: String): Set<String> =
        text.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 && it !in stopWords }
            .toSet()

    private fun jaccard(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val inter = a.intersect(b).size.toDouble()
        val union = a.union(b).size.toDouble()
        return if (union == 0.0) 0.0 else inter / union
    }
}
