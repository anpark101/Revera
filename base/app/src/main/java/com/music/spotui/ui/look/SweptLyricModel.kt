/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * shared/src/jvmSharedMain/kotlin/com/music/bitchord/data/lyrics/LyricLine.kt at edc1e6f.
 * Modified for Myspoti, 2026-10.
 *
 * Changes: renamed SweptLine / SweptWord / SweptSyllable so they do not clash with Myspoti's
 * own lyric entities, which they are built from (see toSwept). The answering vocal, duet
 * sides, translation timing and character stripping are left out for now.
 */
package com.music.spotui.ui.look

/**
 * One word of a line, with the stretch of the song it is sung over.
 *
 * Some sources split long words into syllables. The word is still the unit
 * the line is laid out, lifted and lit in, so [startMs] is the first
 * syllable's start and [endMs] the last one's end; the sweep follows
 * [syllables] where there are some. Empty for a word nobody split, which is
 * most of them — the word is then its own single syllable.
 */
data class SweptWord(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val syllables: List<SweptSyllable> = emptyList(),
) {
    /**
     * How many of [text]'s characters have been sung at [positionMs], as a
     * fraction. Each syllable fills its own characters over its own time, and
     * a pause between two of them rests on the boundary rather than creeping
     * into the next one before it is sung.
     */
    fun charsSungAt(positionMs: Long): Float {
        if (positionMs <= startMs) return 0f
        if (positionMs >= endMs) return text.length.toFloat()
        if (syllables.isEmpty()) {
            val span = (endMs - startMs).coerceAtLeast(1L)
            return (positionMs - startMs).toFloat() / span * text.length
        }
        for (syllable in syllables) {
            if (positionMs < syllable.startMs) return syllable.startChar.toFloat()
            if (positionMs < syllable.endMs) {
                val span = (syllable.endMs - syllable.startMs).coerceAtLeast(1L)
                val through = (positionMs - syllable.startMs).toFloat() / span
                return syllable.startChar + through * (syllable.endChar - syllable.startChar)
            }
        }
        return text.length.toFloat()
    }
}

/**
 * One separately timed piece of a [SweptWord]: the characters [startChar]
 * until [endChar] of the word's text, sung from [startMs] to [endMs].
 */
data class SweptSyllable(
    val startMs: Long,
    val endMs: Long,
    val startChar: Int,
    val endChar: Int,
) {
    companion object {
        /**
         * Tidies a word's syllables into what [SweptWord.charsSungAt] expects: in order,
         * end to end with no characters between them, and covering the whole of a
         * [length]-character word. Empty when there is nothing to split.
         */
        fun normalized(parts: List<SweptSyllable>, length: Int): List<SweptSyllable> {
            val usable = parts
                .filter { it.endChar > it.startChar && it.startChar < length }
                .sortedBy { it.startChar }
            if (usable.size < 2) return emptyList()
            return usable.mapIndexed { index, part ->
                SweptSyllable(
                    startMs = part.startMs,
                    endMs = maxOf(part.startMs, part.endMs),
                    startChar = if (index == 0) 0 else part.startChar,
                    endChar = usable.getOrNull(index + 1)?.startChar ?: length,
                )
            }
        }
    }
}

/**
 * One synced line. [timeMs] is when it starts; [words] is filled only when
 * the source carries word-level timing, otherwise the line highlights whole.
 * [sungUntilMs] is the line's own end where the source states one.
 */
data class SweptLine(
    val timeMs: Long,
    val text: String,
    val words: List<SweptWord> = emptyList(),
    val sungUntilMs: Long? = null,
) {
    val isGap: Boolean get() = text.isEmpty()

    val isWordSynced: Boolean get() = words.isNotEmpty()

    /**
     * Where each of [words] sits in [text], as character ranges.
     *
     * Walked from where the last one ended rather than searched from the start,
     * so a word repeated in the line lines up with its own occurrence — the
     * same walk [revealedChars] does, kept once because the rise reads it on
     * every frame of the line being sung rather than once as it passes.
     */
    val wordSpans: List<IntRange> by lazy(LazyThreadSafetyMode.NONE) {
        var offset = 0
        words.map { word ->
            val start = text.indexOf(word.text, offset).takeIf { it >= 0 } ?: offset
            val end = start + word.text.length
            offset = end
            start until end
        }
    }

    /**
     * Where a tap at character [offset] of [text] plays from: the start of the word under it,
     * or of the word before when it lands between two. The first word, and a line without
     * word timings, play from where the line starts.
     */
    fun startAtChar(offset: Int): Long {
        val index = wordSpans.indexOfLast { it.first <= offset }
        return if (index <= 0) minOf(timeMs, words.firstOrNull()?.startMs ?: timeMs) else words[index].startMs
    }

    /**
     * Where each separately timed piece of the line sits in [text]: a word's
     * syllables where the source split it, the word itself where it did not.
     * The sweep crosses each of these at a steady pace of its own.
     */
    val sweepSpans: List<IntRange> by lazy(LazyThreadSafetyMode.NONE) {
        words.flatMapIndexed { index, word ->
            val span = wordSpans[index]
            if (word.syllables.isEmpty()) {
                listOf(span)
            } else {
                word.syllables.map { (span.first + it.startChar) until (span.first + it.endChar) }
            }
        }
    }

    /**
     * Whether anything on this line is off the floor at [positionMs].
     *
     * Two comparisons, so the lines that are not being sung — which is every
     * line but one, on every frame — settle the question without walking their
     * words to find out that none of them have moved.
     */
    fun isLifted(positionMs: Long): Boolean {
        val first = words.firstOrNull() ?: return false
        if (positionMs <= first.startMs) return false
        // A word animated letter by letter runs on past the ordinary fall — its
        // last letter only starts moving as the word ends. Stopping at the fall
        // would drop that letter back to the line mid-swell.
        return positionMs < words.last().endMs + RISE_MS || isGrowing(positionMs)
    }

    /**
     * The stretch of the song over which anything drawn for this line moves —
     * the sweep, the lift and its settle, a held word's letters — from
     * [animatesFromMs] to [animatesUntilMs]. Before it the line is drawn
     * unsung, after it sung and at rest, and either way exactly the same on
     * every frame — which is what lets a line outside it stop listening to the clock.
     */
    val animatesFromMs: Long by lazy(LazyThreadSafetyMode.NONE) {
        minOf(timeMs, words.firstOrNull()?.startMs ?: timeMs)
    }

    /** See [animatesFromMs]. */
    val animatesUntilMs: Long by lazy(LazyThreadSafetyMode.NONE) {
        val settled = words.lastOrNull()?.let { it.endMs + RISE_MS.toLong() } ?: endMs
        val grown = growingWords.maxOfOrNull { it.restsAtMs } ?: Long.MIN_VALUE
        maxOf(endMs, settled, grown)
    }

    /**
     * How far the word covering [positionMs] has lifted, 0..1.
     *
     * The words don't only light up, they rise as they land and settle back
     * once they are past — the lift travelling along the line is most of what
     * separates singing from a bar sliding across the text.
     *
     * How high a word goes is set by how long it is held — see [liftHeight]:
     * patter barely leaves the line and a carried note goes all the way up.
     * It rises over its own length, so a quick word's small lift is also a
     * quick one, and settles back over [RISE_MS] from its end.
     */
    fun wordLift(index: Int, positionMs: Long): Float {
        val word = words.getOrNull(index) ?: return 0f
        val riseMs = (word.endMs - word.startMs).toFloat().coerceIn(RISE_MIN_MS, RISE_MS)
        val rising = ((positionMs - word.startMs) / riseMs).coerceIn(0f, 1f)
        val falling = (1f - (positionMs - word.endMs) / RISE_MS).coerceIn(0f, 1f)
        return liftHeight(word) * smooth(minOf(rising, falling))
    }

    val hasKnownEnd: Boolean get() = words.isNotEmpty() || sungUntilMs != null

    /**
     * When the last word finishes — or the line's own end where the source
     * gave one, or [timeMs] when nothing did.
     */
    val endMs: Long
        get() = words.lastOrNull()?.endMs ?: sungUntilMs ?: timeMs

    /**
     * How far through the line the singing has got, as a fractional index
     * into [text]. The sweep reveals up to this character.
     *
     * Within a word it interpolates across that word's own span, so a held
     * note draws slowly and a rattled-off one snaps. Whitespace between two
     * words is credited to the gap between them: it fills as the singer moves
     * on rather than jumping ahead of the next word's first letter.
     */
    fun revealedChars(positionMs: Long): Float {
        if (words.isEmpty()) return if (positionMs >= timeMs) text.length.toFloat() else 0f
        val spans = wordSpans
        for (index in words.indices) {
            val word = words[index]
            val span = spans[index]
            val start = span.first
            val end = span.last + 1
            if (positionMs < word.startMs) return start.toFloat()
            if (positionMs < word.endMs) return start + word.charsSungAt(positionMs)
            // Past this word: the trailing space fills over the pause before
            // the next one, so the highlight keeps creeping instead of resting
            // on the word's last letter.
            val next = words.getOrNull(index + 1)
            if (next != null && positionMs < next.startMs) {
                val gapStart = spans[index + 1].first
                val pause = (next.startMs - word.endMs).coerceAtLeast(1L)
                val through = ((positionMs - word.endMs).toFloat() / pause).coerceIn(0f, 1f)
                return end + through * (gapStart - end)
            }
        }
        return text.length.toFloat()
    }

    /**
     * Fills [into] with the current sweep position plus the active vocal phrase's origin and
     * post-pause ceiling at [positionMs], without allocating on the draw path.
     *
     * Across connected singing (`gap < WORD_PAUSE_MS`), this produces **100% BitChord's exact
     * continuous 30 dp wavefront** (`featherOriginChar = phraseStart`, `featherLimitChar = len`
     * or the next post-pause phrase start) — never clamping or resetting between connected words.
     * Only when there is a genuine intra-line vocal silence (`>= WORD_PAUSE_MS`, including after
     * [UNKNOWN_WORD_MAX_MS] on start-only words) does the sweep hold cleanly at the finished
     * word's end with its soft feather resting in the whitespace before the next unsung word, so
     * unsung words stay 0% lit across pauses without making connected singing stiff.
     */
    fun sampleSweepInto(positionMs: Long, into: SweepBounds) {
        val len = text.length
        if (words.isEmpty()) {
            if (positionMs >= timeMs) {
                into.revealedChars = len.toFloat()
                into.featherOriginChar = 0
                into.finishedEndChar = len
                into.featherLimitChar = len
            } else {
                into.revealedChars = 0f
                into.featherOriginChar = 0
                into.finishedEndChar = 0
                into.featherLimitChar = 0
            }
            return
        }
        val spans = wordSpans
        var phraseOriginChar = 0

        fun nextPhraseBoundaryFromWord(fromWordIndex: Int): Int {
            for (wIdx in fromWordIndex until words.size) {
                val w = words[wIdx]
                val wStart = spans[wIdx].first
                if (wIdx > fromWordIndex && w.startMs - words[wIdx - 1].endMs >= WORD_PAUSE_MS) {
                    return wStart
                }
                val syls = w.syllables
                for (sIdx in 1 until syls.size) {
                    if (syls[sIdx].startMs - syls[sIdx - 1].endMs >= SYLLABLE_PAUSE_MS) {
                        val boundary = wStart + syls[sIdx].startChar
                        if (wIdx > fromWordIndex || syls[sIdx].startMs > positionMs) {
                            return boundary
                        }
                    }
                }
            }
            return len
        }

        for (index in words.indices) {
            val word = words[index]
            val span = spans[index]
            val start = span.first
            val end = span.last + 1
            if (index > 0 && word.startMs - words[index - 1].endMs >= WORD_PAUSE_MS) {
                phraseOriginChar = start
            }
            if (positionMs < word.startMs) {
                val prevEnd = if (index > 0) spans[index - 1].last + 1 else 0
                into.revealedChars = if (index == 0) 0f else prevEnd.toFloat()
                into.featherOriginChar = if (index == 0) 0 else phraseOriginChar
                into.finishedEndChar = prevEnd
                into.featherLimitChar = start
                return
            }
            if (positionMs < word.endMs) {
                var origin = phraseOriginChar
                var limit = nextPhraseBoundaryFromWord(index)
                var finished = if (limit < len) limit else len
                var revealed = start + word.charsSungAt(positionMs)
                val syls = word.syllables
                if (syls.isNotEmpty()) {
                    for (sIdx in syls.indices) {
                        val syl = syls[sIdx]
                        val pausedBeforeSyl = sIdx > 0 && syl.startMs - syls[sIdx - 1].endMs >= SYLLABLE_PAUSE_MS
                        if (positionMs < syl.startMs) {
                            val boundary = start + syl.startChar
                            val prevSylEnd = if (sIdx > 0) start + syls[sIdx - 1].endChar else start
                            if (pausedBeforeSyl) {
                                revealed = prevSylEnd.toFloat()
                                finished = prevSylEnd
                                limit = boundary
                            }
                            break
                        }
                        if (pausedBeforeSyl) {
                            origin = start + syl.startChar
                        }
                        if (positionMs < syl.endMs) {
                            for (nextIdx in (sIdx + 1) until syls.size) {
                                val nextSyl = syls[nextIdx]
                                if (nextSyl.startMs - syls[nextIdx - 1].endMs >= SYLLABLE_PAUSE_MS) {
                                    val boundary = start + nextSyl.startChar
                                    finished = start + syls[nextIdx - 1].endChar
                                    limit = boundary
                                    break
                                }
                            }
                            break
                        }
                    }
                }
                into.revealedChars = revealed
                into.featherOriginChar = origin
                into.finishedEndChar = finished
                into.featherLimitChar = limit
                return
            }
            // Advance phraseOriginChar past any completed intra-word syllable pauses inside `word`.
            val doneSyls = word.syllables
            for (sIdx in 1 until doneSyls.size) {
                if (doneSyls[sIdx].startMs - doneSyls[sIdx - 1].endMs >= SYLLABLE_PAUSE_MS) {
                    phraseOriginChar = start + doneSyls[sIdx].startChar
                }
            }
            val next = words.getOrNull(index + 1)
            if (next != null && positionMs < next.startMs) {
                val gapStart = spans[index + 1].first
                val pause = (next.startMs - word.endMs).coerceAtLeast(1L)
                if (pause >= WORD_PAUSE_MS) {
                    // Genuine vocal silence: hold revealedChars at `end` so the sung word is 100%
                    // lit while the soft feather fades across the inter-word space to 0% at
                    // `gapStart`, leaving `next` completely untouched until `next.startMs`.
                    into.revealedChars = end.toFloat()
                    into.featherOriginChar = phraseOriginChar
                    into.finishedEndChar = end
                    into.featherLimitChar = gapStart
                } else {
                    // Connected singing: glide seamlessly across the space with BitChord's full
                    // continuous 30 dp wavefront.
                    val through = ((positionMs - word.endMs).toFloat() / pause).coerceIn(0f, 1f)
                    into.revealedChars = end + through * (gapStart - end)
                    into.featherOriginChar = phraseOriginChar
                    val limit = nextPhraseBoundaryFromWord(index + 1)
                    into.finishedEndChar = if (limit < len) limit else len
                    into.featherLimitChar = limit
                }
                return
            }
        }
        into.revealedChars = len.toFloat()
        into.featherOriginChar = phraseOriginChar
        into.finishedEndChar = len
        into.featherLimitChar = len
    }

    /**
     * How much of a word's lift is left at [positionMs] — its full
     * [liftHeight] while it is being sung, easing to 0 over [RISE_MS] once it
     * is past. Carries the height so a letter-by-letter word comes to rest at
     * exactly the lift [wordLift] hands it over to.
     */
    fun wordFall(index: Int, positionMs: Long): Float {
        val word = words.getOrNull(index) ?: return 0f
        val falling = (1f - (positionMs - word.endMs) / RISE_MS).coerceIn(0f, 1f)
        return liftHeight(word) * smooth(falling)
    }

    /**
     * The words held long enough to be worth animating letter by letter: the
     * one moment in a line where there is time to see anything happen to a
     * word. Each letter of one swells, lifts and lights in turn — see
     * [GrowingWord] for the shape of it. Rare by design.
     */
    val growingWords: List<GrowingWord> by lazy(LazyThreadSafetyMode.NONE) {
        words.mapIndexedNotNull { index, word ->
            if (word.canGrow()) GrowingWord(index, word) else null
        }
    }

    /** The letter-by-letter treatment for word [index], where it has earned one. */
    fun growingAt(index: Int): GrowingWord? =
        growingWords.firstOrNull { it.index == index }

    /**
     * Whether any word on this line is mid-flight at [positionMs]. Answered
     * without touching the words themselves, so the lines that have no held
     * word — which is most of them — settle it in a comparison.
     */
    fun isGrowing(positionMs: Long): Boolean = growingWords.any {
        positionMs >= it.startMs && positionMs <= it.restsAtMs
    }
}

/**
 * Snapshot of where a [SweptLine]'s sweep and its soft leading feather sit at a given millisecond,
 * filled in place by [SweptLine.sampleSweepInto] to avoid per-frame allocations.
 */
class SweepBounds {
    /** Fractional character index in [SweptLine.text] that has been sung solid so far. */
    var revealedChars: Float = 0f

    /**
     * Character index where the currently active word (or post-pause syllable) began, so the
     * leading feather grows smoothly from 0 px at the start of each word instead of popping open.
     */
    var featherOriginChar: Int = 0

    /**
     * End character index of the last finished sung piece before [featherLimitChar], used to place
     * the hard clip ceiling cleanly in the whitespace before an upcoming unsung word.
     */
    var finishedEndChar: Int = 0

    /**
     * Character index of the next unsung word (or paused syllable) whose `startMs > positionMs`.
     * The leading feather must never cross past this boundary into an unsung word.
     */
    var featherLimitChar: Int = 0
}

/** Minimum silence between two words on the same line to treat as an audible vocal pause. */
internal const val WORD_PAUSE_MS = 280L

/** Minimum silence between two syllables of the same word to treat as an audible mid-word pause. */
internal const val SYLLABLE_PAUSE_MS = 280L

/**
 * The longest a word whose end is unknown is taken to be sung. Spotify's own word timings (and
 * an extension's words without `end`) give only starts: run up to the next word, a word before a
 * pause filled slowly across all of it and finished late next to line-timed lyrics (reported).
 */
private const val UNKNOWN_WORD_MAX_MS = 700L

/** Scripts written without spaces between words (BitChord SyllableRuns.kt). */
private fun Char.isUnspacedScript(): Boolean =
    this in '\u3400'..'\u9FFF' || // Han
        this in '\u3040'..'\u30FF' || // hiragana and katakana
        this in '\u3000'..'\u303F' || // CJK punctuation
        this in '\uFF00'..'\uFFEF' || // full-width forms
        this in '\u0E00'..'\u0E7F' // Thai

/**
 * Myspoti's lyric line as the sweep draws it. Glues adjacent syllables of a single word into
 * one [SweptWord] carrying per-syllable [SweptSyllable] timings (matching BitChord's TtmlLyrics
 * and SyllableRuns), while keeping unspaced CJK scripts distinct. A word whose end is unknown (0)
 * runs until the next word starts, or [sungUntilMs] / [nextLineMs] for the last one, for
 * [UNKNOWN_WORD_MAX_MS] at most.
 */
fun com.music.spotui.data.entity.LyricLine.toSwept(nextLineMs: Long? = null): SweptLine {
    val source = words.orEmpty()
    if (source.isEmpty()) {
        return SweptLine(timeMs, text, emptyList(), sungUntilMs = sungUntilMs)
    }
    data class ResolvedPiece(val startMs: Long, val endMs: Long, val raw: String, val trimmed: String)
    val pieces = source.mapIndexedNotNull { index, word ->
        val trimmed = word.text.trim()
        if (trimmed.isEmpty()) return@mapIndexedNotNull null
        val next = source.drop(index + 1).firstOrNull { it.text.isNotBlank() }?.startMs
            ?: sungUntilMs?.takeIf { it > word.startMs }
            ?: nextLineMs
            ?: (word.startMs + 500L)
        val end = if (word.endMs > word.startMs) word.endMs else minOf(next, word.startMs + UNKNOWN_WORD_MAX_MS)
        ResolvedPiece(word.startMs, maxOf(word.startMs, end), word.text, trimmed)
    }
    if (pieces.isEmpty()) {
        return SweptLine(timeMs, text, emptyList(), sungUntilMs = sungUntilMs)
    }

    val swept = ArrayList<SweptWord>(pieces.size)
    val current = StringBuilder()
    val parts = ArrayList<SweptSyllable>(4)
    var wordStart = 0L
    var wordEnd = 0L
    var cursorInLine = 0
    var lastMatchedEnd = -1
    val rawHasSpaces = pieces.any { p -> p.raw.any(Char::isWhitespace) }

    fun attachTrailingInlinePunctuation() {
        if (current.isEmpty() || lastMatchedEnd < 0 || lastMatchedEnd >= text.length) return
        var p = lastMatchedEnd
        while (p < text.length && !text[p].isWhitespace() && !text[p].isLetterOrDigit() && !text[p].isUnspacedScript()) {
            p++
        }
        if (p > lastMatchedEnd) {
            // Only attach if no upcoming piece starts inside [lastMatchedEnd, p)
            current.append(text, lastMatchedEnd, p)
            lastMatchedEnd = p
            cursorInLine = p
        }
    }

    fun flush() {
        if (current.isNotEmpty()) {
            val built = current.toString()
            swept += SweptWord(
                startMs = wordStart,
                endMs = maxOf(wordStart, wordEnd),
                text = built,
                syllables = SweptSyllable.normalized(parts, built.length),
            )
        }
        current.setLength(0)
        parts.clear()
        lastMatchedEnd = -1
    }

    for (i in pieces.indices) {
        val piece = pieces[i]
        val foundAt = text.indexOf(piece.trimmed, cursorInLine)
        val betweenInLine = if (foundAt >= 0 && lastMatchedEnd in 0..foundAt) {
            text.substring(lastMatchedEnd, foundAt)
        } else {
            null
        }
        val separatedByRawSpace = rawHasSpaces && (
            piece.raw.first().isWhitespace() ||
                (i > 0 && pieces[i - 1].raw.last().isWhitespace())
            )
        val canJoinScript = current.isNotEmpty() &&
            !current.last().isUnspacedScript() &&
            !piece.trimmed.first().isUnspacedScript()
        val joinsInLine = when {
            betweenInLine != null -> betweenInLine.none(Char::isWhitespace) && betweenInLine.length <= 2
            else -> rawHasSpaces && !separatedByRawSpace
        }
        val joins = canJoinScript && !separatedByRawSpace && joinsInLine

        if (!joins) {
            if (current.isNotEmpty() && (foundAt < 0 || foundAt > lastMatchedEnd)) {
                val limit = if (foundAt >= 0) foundAt else text.length
                var p = lastMatchedEnd
                while (p in 0 until limit && !text[p].isWhitespace() && !text[p].isLetterOrDigit() && !text[p].isUnspacedScript()) {
                    p++
                }
                if (p > lastMatchedEnd && lastMatchedEnd >= 0) {
                    current.append(text, lastMatchedEnd, p)
                    lastMatchedEnd = p
                    cursorInLine = p
                }
            }
            flush()
        } else if (!betweenInLine.isNullOrEmpty()) {
            current.append(betweenInLine)
        }

        if (current.isEmpty()) {
            wordStart = piece.startMs
            wordEnd = piece.startMs
        }
        val from = current.length
        current.append(piece.trimmed)
        parts += SweptSyllable(piece.startMs, piece.endMs, from, current.length)
        wordEnd = maxOf(wordEnd, piece.endMs)
        if (foundAt >= 0) {
            lastMatchedEnd = foundAt + piece.trimmed.length
            cursorInLine = lastMatchedEnd
        }
    }
    attachTrailingInlinePunctuation()
    flush()

    val effectiveStart = minOf(timeMs, swept.first().startMs)
    return SweptLine(effectiveStart, text, swept, sungUntilMs = sungUntilMs)
}

/**
 * One word held long enough to be animated a letter at a time.
 *
 * Every letter runs the same three-beat move — swell up and forward, hold, then
 * settle back to the small lift every sung word carries — but each one starts
 * [GROW_STAGGER] of the word's own length after the one before it, so the
 * movement travels along the word instead of the whole thing pulsing at once.
 *
 * The peaks differ letter by letter as well. Later letters of a long word, and
 * every letter of a word that is only just held long enough to qualify, move
 * and light less: without that a seven-letter word read as a wave with a tail
 * that kept going after the singer had stopped.
 *
 * Peaks are precomputed here because they depend only on the word — its length
 * and how long it is held — while the frame only ever asks where in the move a
 * given letter has got to.
 */
class GrowingWord internal constructor(
    /** Which of the line's words this is. */
    val index: Int,
    word: SweptWord,
) {
    val startMs: Long = word.startMs
    val endMs: Long = word.endMs

    private val chars: Int = word.text.length
    private val scalePeak = FloatArray(chars)
    private val shiftPeak = FloatArray(chars)
    private val risePeak = FloatArray(chars)
    private val bloomPeak = FloatArray(chars)

    /** When the last letter has finished moving and is just sitting lifted. */
    val restsAtMs: Long

    init {
        val held = (endMs - startMs).coerceAtLeast(1L).toFloat()
        // How much of the full treatment this word has earned. Cubed, so the
        // difference between a word held for a second and one held for three is
        // most of the range and everything under a second is barely anything —
        // the alternative reads as every word twitching.
        val earned = ((held - GROW_RAMP_MIN_MS) / (GROW_RAMP_MAX_MS - GROW_RAMP_MIN_MS))
            .coerceIn(0f, 1f)
            .let { it * it * it }
        val decay = decayRate(chars, held)
        // A word barely over the line glows less than one held twice as long,
        // and a long word spreads what it has over more letters.
        val bloomPace = minOf(GROW_BLOOM_PACE_MAX, held / GROW_BLOOM_PACE_MS)
        val bloomSpread = when {
            chars <= 3 -> GROW_BLOOM_SHORT
            chars >= 6 -> GROW_BLOOM_LONG
            else -> 1f
        }
        // Short words swell a little more, having fewer letters to do it with.
        val base = if (chars <= 3) GROW_BASE_SHORT else GROW_BASE_LONG
        val liftPace = (held / GROW_LIFT_PACE_MS).coerceIn(GROW_LIFT_FLOOR, 1f)

        for (i in 0 until chars) {
            val place = if (chars > 1) i.toFloat() / (chars - 1) else 0f
            val reach = earned * (1f - place * decay)
            val scale = 1f + base + reach * GROW_SCALE_RANGE
            scalePeak[i] = scale * GROW_SCALE_TRIM
            bloomPeak[i] = (GROW_BLOOM_FLOOR + reach * GROW_BLOOM_RANGE) * bloomPace * bloomSpread
            // The lift is read off the swell rather than set on its own: a
            // letter that grows more rises further, which is what keeps the two
            // reading as one movement instead of two.
            risePeak[i] = ((scale - 1f) / GROW_SCALE_CEILING) * liftPace
            // Letters lean away from the middle of the word as it swells, so it
            // opens outwards rather than every letter sliding the same way.
            val centre = (i + 0.5f) / chars
            shiftPeak[i] = (centre - 0.5f) * 2f * (scale - 1f) * GROW_SHIFT_EM * GROW_SCALE_TRIM
        }

        val last = (chars - 1).coerceAtLeast(0) * GROW_STAGGER + GROW_SPAN
        restsAtMs = startMs + (held * last).toLong()
    }

    /**
     * Where letter [charIndex] has got to at [positionMs], written into [into]
     * rather than returned: this runs for every letter of the word on every
     * frame, three times over — dim copy, lit copy and bloom — and a line's
     * worth of short-lived objects per frame is a cost with nothing to show
     * for it.
     *
     * [CharGrowth.rise] comes back in multiples of the ordinary sung-word lift,
     * and [CharGrowth.shift] in ems, so the caller converts once with the font
     * size it is actually drawing at.
     */
    fun sampleInto(charIndex: Int, positionMs: Long, into: CharGrowth) {
        val span = (endMs - startMs).coerceAtLeast(1L).toFloat()
        val elapsed = positionMs - startMs - charIndex * span * GROW_STAGGER
        val phase = (elapsed / (span * GROW_SPAN)).coerceIn(0f, 1f)
        val peakScale = scalePeak[charIndex]
        when {
            phase < GROW_IN -> {
                val t = smooth(phase / GROW_IN)
                into.scale = 1f + (peakScale - 1f) * t
                into.shift = shiftPeak[charIndex] * t
                into.rise = risePeak[charIndex] * t
                into.bloom = bloomPeak[charIndex] * t
            }
            phase < GROW_HOLD -> {
                into.scale = peakScale
                into.shift = shiftPeak[charIndex]
                into.rise = risePeak[charIndex]
                into.bloom = bloomPeak[charIndex]
            }
            phase < GROW_OUT -> {
                val t = smooth((phase - GROW_HOLD) / (GROW_OUT - GROW_HOLD))
                into.scale = peakScale + (1f - peakScale) * t
                into.shift = shiftPeak[charIndex] * (1f - t)
                into.rise = risePeak[charIndex] + (GROW_REST - risePeak[charIndex]) * t
                into.bloom = bloomPeak[charIndex] * (1f - t)
            }
            else -> {
                into.scale = 1f
                into.shift = 0f
                into.rise = GROW_REST
                into.bloom = 0f
            }
        }
    }
}

/** Where one letter of a [GrowingWord] is, filled in by [GrowingWord.sampleInto]. */
class CharGrowth {
    /** Swell, about the letter's own centre. 1 is the letter as laid out. */
    var scale: Float = 1f

    /** Lean away from the middle of the word, in ems. */
    var shift: Float = 0f

    /** Lift, in multiples of the ordinary sung-word rise. */
    var rise: Float = 0f

    /** Bloom, 0..1, at its own peak partway up rather than at the top. */
    var bloom: Float = 0f
}

/** How long a word takes to rise, and to settle back down once it is past. */
private const val RISE_MS = 700f

/** The quickest a word ever rises: a 90 ms syllable snapping up reads as a twitch. */
private const val RISE_MIN_MS = 250f

/**
 * How far up a word goes, as a share of the full lift, from how long it is held.
 *
 * A word sung in [LIFT_QUICK_MS] or less only nudges up by [LIFT_FLOOR]; one
 * held for [LIFT_HELD_MS] or more goes the whole way. Eased between the two, so
 * the words of an ordinary line differ from one another by a little rather than
 * falling into "up" and "not up".
 */
private fun liftHeight(word: SweptWord): Float {
    val held = (word.endMs - word.startMs).toFloat()
    val through = ((held - LIFT_QUICK_MS) / (LIFT_HELD_MS - LIFT_QUICK_MS)).coerceIn(0f, 1f)
    return LIFT_FLOOR + (1f - LIFT_FLOOR) * smooth(through)
}

private const val LIFT_QUICK_MS = 150f
private const val LIFT_HELD_MS = 900f
private const val LIFT_FLOOR = 0.25f

/** Ease in and out of the ends, so the lift has no corners on it. */
private fun smooth(fraction: Float) = fraction * fraction * (3f - 2f * fraction)

/**
 * Whether this word is held long enough, and is short enough, to be animated a
 * letter at a time.
 *
 * The thresholds are steeper for short words than the length alone suggests: a
 * two-letter word held for a second is a held note, whereas a seven-letter one
 * held for the same second is just being sung at an ordinary pace, and only the
 * first of those has anything to show.
 *
 * Scripts whose letters are not laid out side by side independently are left
 * alone — Han, kana and Hangul draw as blocks, and right-to-left scripts join
 * up, so moving one letter of a word would come apart rather than swell. A
 * hyphenated word is really two words and would break at the hyphen.
 */
private fun SweptWord.canGrow(): Boolean {
    val length = text.length
    if (length == 0 || length > GROW_MAX_CHARS) return false
    if ('-' in text || text.any { it.isBlockScript() || it.isJoinedScript() }) return false
    val held = endMs - startMs
    return when {
        length == 1 -> held >= GROW_MIN_SOLO_MS
        length <= 3 -> held >= GROW_MIN_SHORT_MS + (length - 2) * GROW_SHORT_STEP_MS
        length == 4 -> held >= GROW_MIN_FOUR_MS
        else -> held >= GROW_MIN_LONG_MS && held >= length * GROW_MS_PER_CHAR
    }
}

/**
 * How much of the movement is taken back off the later letters of a word.
 *
 * Two reasons to hold back. A long word is a lot of letters to run a wave
 * through, and left flat the tail of it is still swelling well after the singer
 * has moved on. A word held only just long enough to qualify has no room for a
 * wave at all, so the whole thing is damped towards a single swell.
 */
private fun decayRate(length: Int, heldMs: Float): Float {
    val long = length > GROW_DECAY_LONG_CHARS
    val quick = heldMs < GROW_DECAY_QUICK_MS
    if (!long && !quick) return 0f
    var strength = 0f
    if (long) {
        strength += minOf((length - GROW_DECAY_LONG_CHARS) / 5f, 1f) * GROW_DECAY_LONG
    }
    if (quick) {
        val short = maxOf(0f, 1f - (heldMs - GROW_DECAY_QUICK_FLOOR_MS) / 400f)
        strength += short * if (length > 3) GROW_DECAY_QUICK else GROW_DECAY_QUICK_TINY
    }
    return minOf(strength, GROW_DECAY_MAX)
}

private fun Char.isBlockScript(): Boolean =
    this in '一'..'鿿' || this in '぀'..'ゟ' ||
        this in '゠'..'ヿ' || this in '가'..'힯'

private fun Char.isJoinedScript(): Boolean =
    this in '֐'..'ࣿ'

/** Longest word worth running a wave through; past this it reads as a ripple. */
private const val GROW_MAX_CHARS = 7

/** How long a word of each length has to be held before it qualifies. */
private const val GROW_MIN_SOLO_MS = 1_100L
private const val GROW_MIN_SHORT_MS = 1_360L
private const val GROW_SHORT_STEP_MS = 140L
private const val GROW_MIN_FOUR_MS = 1_050L
private const val GROW_MIN_LONG_MS = 900L
private const val GROW_MS_PER_CHAR = 200L

private const val GROW_DECAY_LONG_CHARS = 5
private const val GROW_DECAY_QUICK_MS = 1_200f
private const val GROW_DECAY_QUICK_FLOOR_MS = 800f
private const val GROW_DECAY_LONG = 0.4f
private const val GROW_DECAY_QUICK = 0.3f
private const val GROW_DECAY_QUICK_TINY = 0.1f
private const val GROW_DECAY_MAX = 0.7f

/**
 * Each letter starts this far — as a share of the word's own length — after the
 * one before it, so the swell travels rather than pulsing.
 */
private const val GROW_STAGGER = 0.09f

/** The whole move runs half again as long as the word is held. */
private const val GROW_SPAN = 1.5f

/** Up by [GROW_IN], held to [GROW_HOLD], settled by [GROW_OUT]. */
private const val GROW_IN = 0.25f
private const val GROW_HOLD = 0.30f
private const val GROW_OUT = 0.75f

/** Where a letter comes to rest: the same small lift every sung word carries. */
private const val GROW_REST = 1f

/** The window over which a longer hold earns more of the treatment. */
private const val GROW_RAMP_MIN_MS = 400f
private const val GROW_RAMP_MAX_MS = 3_000f

/** Swell every qualifying letter gets, and the range the hold adds on top. */
private const val GROW_BASE_SHORT = 0.05f
private const val GROW_BASE_LONG = 0.04f
private const val GROW_SCALE_RANGE = 0.08f

/** The most any letter swells, which is what [GrowingWord] reads the lift off. */
private const val GROW_SCALE_CEILING = 0.1f

/** Taken back off the swell so it stops a hair short of the ceiling. */
private const val GROW_SCALE_TRIM = 0.98f

/** Lean, as a share of the font size at full swell. */
private const val GROW_SHIFT_EM = 25f / 34f

/** The bloom's floor, and what the hold adds to it. */
private const val GROW_BLOOM_FLOOR = 0.35f
private const val GROW_BLOOM_RANGE = 0.45f
private const val GROW_BLOOM_PACE_MS = 1_500f
private const val GROW_BLOOM_PACE_MAX = 1.1f
private const val GROW_BLOOM_SHORT = 0.85f
private const val GROW_BLOOM_LONG = 1.1f

/** A word held this long lifts as far as it is going to. */
private const val GROW_LIFT_PACE_MS = 2_000f
private const val GROW_LIFT_FLOOR = 0.3f
