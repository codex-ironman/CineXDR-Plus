@file:OptIn(ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
package com.cinexdr

import kotlinx.cinterop.*
import kotlinx.coroutines.*
import platform.AVFAudio.*
import platform.Foundation.NSLocale
import platform.Foundation.NSRange
import platform.Foundation.preferredLanguages
import platform.darwin.NSObject
import kotlin.coroutines.resume

/** What the synthesizer tells as it goes: a sentence done, a word begun. */
private class Spoken(val done: () -> Unit, val word: (Int, Int) -> Unit) : NSObject(), AVSpeechSynthesizerDelegateProtocol {
    @ObjCSignatureOverride
    override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, didFinishSpeechUtterance: AVSpeechUtterance) = done()
    @ObjCSignatureOverride
    override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, didCancelSpeechUtterance: AVSpeechUtterance) = done()
    override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, willSpeakRangeOfSpeechString: CValue<NSRange>, utterance: AVSpeechUtterance) {
        willSpeakRangeOfSpeechString.useContents { word(location.toInt(), (location + length).toInt()) }
    }
}

/** The iPhone's own voices, with the word being said. */
internal class IosVoice : Voice {
    private var waiting: CancellableContinuation<Unit>? = null
    private var words: ((Int, Int) -> Unit)? = null
    private val told = Spoken({ val c = waiting; waiting = null; if (c?.isActive == true) c.resume(Unit) }, { a, b -> words?.invoke(a, b) })
    private val synth = AVSpeechSynthesizer().also { it.delegate = told }

    override suspend fun voices(): List<VoiceChoice> = AVSpeechSynthesisVoice.speechVoices().mapNotNull { it as? AVSpeechSynthesisVoice }.map { v ->
        VoiceChoice(v.identifier, v.name, v.language, when (v.gender) { AVSpeechSynthesisVoiceGender.AVSpeechSynthesisVoiceGenderFemale -> true; AVSpeechSynthesisVoiceGender.AVSpeechSynthesisVoiceGenderMale -> false; else -> null },
            (v.quality.toInt() - 1).coerceIn(0, 2))
    }

    override suspend fun say(text: String, language: String?, rate: Float, voice: String?, onWord: (Int, Int) -> Unit) = withContext(Dispatchers.Main) {
        runCatching { AVAudioSession.sharedInstance().setCategory(AVAudioSessionCategoryPlayback, null) }
        val u = AVSpeechUtterance.speechUtteranceWithString(text)
        val here = NSLocale.preferredLanguages.firstOrNull() as? String
        (voiceFor(voices(), voice, language, here)?.let { AVSpeechSynthesisVoice.voiceWithIdentifier(it) } ?: language?.let { AVSpeechSynthesisVoice.voiceWithLanguage(it) })?.let { u.voice = it }
        // AVSpeechUtteranceDefaultSpeechRate is 0.5, and as fast as it goes 1.
        u.rate = (AVSpeechUtteranceDefaultSpeechRate * rate).coerceIn(AVSpeechUtteranceMinimumSpeechRate, AVSpeechUtteranceMaximumSpeechRate)
        words = onWord
        try {
            suspendCancellableCoroutine { c ->
                waiting = c
                c.invokeOnCancellation { synth.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate) }
                synth.speakUtterance(u)
            }
        } finally { words = null; waiting = null }
    }
    override fun stop() { synth.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate) }
}
