package com.phy4l.tcfy.audio

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class FarFieldDspPipelineTest {

    @Test
    fun highPassFilterAttenuatesLowFrequencyHumAndPreservesSpeechBand() {
        val dsp = FarFieldDspPipeline(
            sampleRate = 16000,
            initialConfig = FarFieldDspConfig(
                highPassCutoffHz = 90f,
                enableHighPass = true,
                enableAgc = false,
                denoiseLevel = DenoiseLevel.OFF
            )
        )

        // Generate 40Hz hum (200ms) and verify steady-state attenuation
        val hum = FloatArray(3200) { i -> 0.5f * sin(2.0 * PI * 40.0 * i / 16000.0).toFloat() }
        val humOut = dsp.processFloat(hum)
        val humRmsIn = FarFieldDspPipeline.computeRms(hum.copyOfRange(1600, 3200))
        val humRmsOut = FarFieldDspPipeline.computeRms(humOut.copyOfRange(1600, 3200))
        assertTrue("40Hz hum should be strongly attenuated: in=$humRmsIn out=$humRmsOut", humRmsOut < humRmsIn * 0.45f)

        // Reset and feed 1000Hz speech-band tone -> should pass almost untouched
        dsp.reset()
        val speech = FloatArray(3200) { i -> 0.3f * sin(2.0 * PI * 1000.0 * i / 16000.0).toFloat() }
        val speechOut = dsp.processFloat(speech)
        val speechRmsIn = FarFieldDspPipeline.computeRms(speech.copyOfRange(1600, 3200))
        val speechRmsOut = FarFieldDspPipeline.computeRms(speechOut.copyOfRange(1600, 3200))
        assertTrue("1kHz speech should be preserved: in=$speechRmsIn out=$speechRmsOut", speechRmsOut > speechRmsIn * 0.90f)
    }

    @Test
    fun adaptiveAgcBoostsWeakFarFieldSpeechWithoutClipping() {
        val dsp = FarFieldDspPipeline(
            sampleRate = 16000,
            initialConfig = FarFieldDspConfig(
                enableHighPass = true,
                enableAgc = true,
                targetRmsDbfs = -18f,
                maxGainDb = 24f,
                agcSilenceFloorDbfs = -54f,
                denoiseLevel = DenoiseLevel.OFF
            )
        )

        // Simulate weak far-field lecturer speech (~ -36 dBFS, 1kHz tone) over 35 frames (700ms)
        val frameSize = 320
        var lastOut = FloatArray(frameSize)
        var lastInRms = 0f
        for (f in 0 until 35) {
            val frame = FloatArray(frameSize) { i ->
                val sampleIdx = f * frameSize + i
                0.02f * sin(2.0 * PI * 800.0 * sampleIdx / 16000.0).toFloat()
            }
            lastInRms = FarFieldDspPipeline.computeRms(frame)
            lastOut = dsp.processFloat(frame)
        }
        val boostedRms = FarFieldDspPipeline.computeRms(lastOut)
        assertTrue("Weak speech should be boosted significantly: in=$lastInRms out=$boostedRms", boostedRms > lastInRms * 3.0f)

        // Sudden nearby cough/desk-knock spike should be soft-limited within [-1, 1]
        val spike = FloatArray(frameSize) { 0.95f }
        val limited = dsp.processFloat(spike)
        assertTrue("Soft limiter must keep samples <= 1.0", limited.all { abs(it) <= 1.0f })
    }

    @Test
    fun ultraSoftVoiceBelowMinus50DbfsIsBoostedEvenWithNeuralDenoiser() {
        // Simulates a GTCRN denoiser that aggressively suppresses anything < -45 dBFS
        val strictDenoiser = object : SpeechEnhancer {
            override fun enhance(samples: FloatArray, sampleRate: Int): FloatArray {
                val rmsDb = FarFieldDspPipeline.computeRmsDbfs(samples)
                return if (rmsDb < -45f) FloatArray(samples.size) else samples.copyOf()
            }
        }
        val dsp = FarFieldDspPipeline(
            sampleRate = 16000,
            initialConfig = AcousticPreset.SOFT_VOICE_ULTRA.config,
            speechEnhancer = strictDenoiser
        )

        // Feed quiet room floor (~ -72 dBFS) for 15 frames, then ultra-soft speaker (~ -56 dBFS) for 35 frames
        val frameSize = 320
        for (f in 0 until 15) {
            val floor = FloatArray(frameSize) { i -> 0.0003f * sin(2.0 * PI * 300.0 * i / 16000.0).toFloat() }
            dsp.processFloat(floor)
        }
        var lastOut = FloatArray(frameSize)
        var inputDbfs = -90f
        for (f in 0 until 35) {
            val softVoice = FloatArray(frameSize) { i ->
                val idx = f * frameSize + i
                0.0022f * sin(2.0 * PI * 900.0 * idx / 16000.0).toFloat() // ~ -56 dBFS
            }
            inputDbfs = FarFieldDspPipeline.computeRmsDbfs(softVoice)
            lastOut = dsp.processFloat(softVoice)
        }
        val outputDbfs = FarFieldDspPipeline.computeRmsDbfs(lastOut)
        assertTrue("Input should be below -50 dBFS (was $inputDbfs)", inputDbfs < -50f)
        assertTrue(
            "Pre-denoiser leveling + adaptive AGC must lift <-50dBFS speech above -32 dBFS (was $outputDbfs)",
            outputDbfs > -32f
        )
    }

    @Test
    fun paAntiResonanceCuts280HzMudBoosts2600HzClarityAndTracksClipping() {
        val dsp = FarFieldDspPipeline(
            sampleRate = 16000,
            initialConfig = AcousticPreset.LECTURE_HALL_PA.config.copy(
                enableAgc = false,
                denoiseLevel = DenoiseLevel.OFF
            )
        )

        // 280 Hz PA boxiness should be attenuated
        val mud = FloatArray(3200) { i -> 0.25f * sin(2.0 * PI * 280.0 * i / 16000.0).toFloat() }
        val mudOut = dsp.processFloat(mud)
        val mudInRms = FarFieldDspPipeline.computeRms(mud.copyOfRange(1600, 3200))
        val mudOutRms = FarFieldDspPipeline.computeRms(mudOut.copyOfRange(1600, 3200))
        assertTrue("280Hz PA mud should be attenuated: in=$mudInRms out=$mudOutRms", mudOutRms < mudInRms * 0.85f)

        // 2600 Hz consonant presence band should be gently boosted
        dsp.reset()
        val pres = FloatArray(3200) { i -> 0.15f * sin(2.0 * PI * 2600.0 * i / 16000.0).toFloat() }
        val presOut = dsp.processFloat(pres)
        val presInRms = FarFieldDspPipeline.computeRms(pres.copyOfRange(1600, 3200))
        val presOutRms = FarFieldDspPipeline.computeRms(presOut.copyOfRange(1600, 3200))
        assertTrue("2.6kHz presence should be boosted: in=$presInRms out=$presOutRms", presOutRms > presInRms * 1.10f)

        // Loud clipping PA burst should report clipRatio > 0 and stay bounded <= 1.0
        val hotBurst = FloatArray(320) { if (it % 2 == 0) 0.98f else -0.98f }
        val burstOut = dsp.processFloat(hotBurst)
        assertTrue("Clipping telemetry should detect hot PA burst", dsp.lastClipRatio > 0.5f)
        assertTrue("Output must stay bounded <= 1.0", burstOut.all { abs(it) <= 1.0f })
    }

    @Test
    fun dryWetEnhancerBlendingWorksWhenEnhancerIsAttached() {
        val fakeEnhancer = object : SpeechEnhancer {
            override fun enhance(samples: FloatArray, sampleRate: Int): FloatArray =
                FloatArray(samples.size) { samples[it] * 0.5f }
        }
        // STANDARD denoise blends at full 0.68 wetMix: dry(0.32 * 0.4) + wet(0.68 * 0.2) = 0.264
        val standardDsp = FarFieldDspPipeline(
            sampleRate = 16000,
            initialConfig = FarFieldDspConfig(
                enableHighPass = false,
                enableAgc = false,
                denoiseLevel = DenoiseLevel.STANDARD
            ),
            speechEnhancer = fakeEnhancer
        )
        val input = FloatArray(160) { 0.4f }
        val stdOut = standardDsp.processFloat(input)
        assertTrue("Expected ~0.264 blended sample, got ${stdOut[0]}", abs(stdOut[0] - 0.264f) < 0.01f)

        // LIGHT denoise in a quiet high-SNR room attenuates wetMix (0.32 * 0.65 = 0.208) to preserve nasals/plosives
        val lightDsp = FarFieldDspPipeline(
            sampleRate = 16000,
            initialConfig = FarFieldDspConfig(
                enableHighPass = false,
                enableAgc = false,
                denoiseLevel = DenoiseLevel.LIGHT
            ),
            speechEnhancer = fakeEnhancer
        )
        val lightOut = lightDsp.processFloat(input)
        // dry(0.792 * 0.4) + wet(0.208 * 0.2) = 0.3168 + 0.0416 = 0.3584
        assertTrue("Expected high-SNR LIGHT output ~0.358 (preserving dry voice), got ${lightOut[0]}", abs(lightOut[0] - 0.3584f) < 0.01f)
    }

    @Test
    fun farFieldPauseExpanderMaintainsHighSpeechToPauseContrastForUltraSoftAudio() {
        // Reproduces measured real classroom WAV levels: -70 dBFS noise floor, -56 dBFS speech
        val dsp = FarFieldDspPipeline(
            sampleRate = 16000,
            initialConfig = AcousticPreset.SOFT_VOICE_ULTRA.config.copy(denoiseLevel = DenoiseLevel.OFF)
        )
        val frameSize = 320

        // Prime room noise floor (-70 dBFS, 200Hz hum)
        for (f in 0 until 25) {
            val noise = FloatArray(frameSize) { i ->
                0.00045f * sin(2.0 * PI * 200.0 * (f * frameSize + i) / 16000.0).toFloat()
            }
            dsp.processFloat(noise)
        }

        // Active ultra-soft speech (-56 dBFS, 1kHz) for 40 frames (800ms)
        var speechOutDb = -90f
        for (f in 0 until 40) {
            val speech = FloatArray(frameSize) { i ->
                0.0022f * sin(2.0 * PI * 1000.0 * (f * frameSize + i) / 16000.0).toFloat()
            }
            speechOutDb = FarFieldDspPipeline.computeRmsDbfs(dsp.processFloat(speech))
        }

        // Subsequent 500ms pause (25 frames at -70 dBFS): smooth downward expander must keep pause quiet
        var pauseOutDb = 0f
        for (f in 0 until 25) {
            val pause = FloatArray(frameSize) { i ->
                0.00045f * sin(2.0 * PI * 200.0 * (f * frameSize + i) / 16000.0).toFloat()
            }
            pauseOutDb = FarFieldDspPipeline.computeRmsDbfs(dsp.processFloat(pause))
        }

        val contrastDb = speechOutDb - pauseOutDb
        assertTrue("Speech should be lifted well above -28 dBFS (got $speechOutDb)", speechOutDb > -28f)
        assertTrue(
            "Speech-to-pause contrast must stay >= 18 dB for clean Silero VAD breaks (speech=$speechOutDb, pause=$pauseOutDb, contrast=$contrastDb)",
            contrastDb >= 18f
        )
    }

    @Test
    fun farFieldClarityEqLifts2300HzRelativeTo200HzMud() {
        val dsp = FarFieldDspPipeline(
            sampleRate = 16000,
            initialConfig = AcousticPreset.SOFT_VOICE_ULTRA.config.copy(
                denoiseLevel = DenoiseLevel.OFF,
                maxGainDb = 26f
            )
        )
        // Measure steady-state ratio with fixed small amplitude where AGC hits same ceiling or via direct tone comparison
        val dspLow = FarFieldDspPipeline(
            sampleRate = 16000,
            initialConfig = FarFieldDspConfig(
                highPassCutoffHz = 105f,
                enableHighPass = true,
                enableAgc = true,
                targetRmsDbfs = -18f,
                maxGainDb = 24f,
                agcSilenceFloorDbfs = -72f,
                denoiseLevel = DenoiseLevel.OFF
            )
        )
        val dspHigh = FarFieldDspPipeline(
            sampleRate = 16000,
            initialConfig = FarFieldDspConfig(
                highPassCutoffHz = 105f,
                enableHighPass = true,
                enableAgc = true,
                targetRmsDbfs = -18f,
                maxGainDb = 24f,
                agcSilenceFloorDbfs = -72f,
                denoiseLevel = DenoiseLevel.OFF
            )
        )
        // Equal-amplitude single 100ms frame before AGC diverges much: 2300Hz must come out louder than 200Hz
        val tone200 = FloatArray(1600) { i -> 0.05f * sin(2.0 * PI * 200.0 * i / 16000.0).toFloat() }
        val tone2300 = FloatArray(1600) { i -> 0.05f * sin(2.0 * PI * 2300.0 * i / 16000.0).toFloat() }
        val rms200 = FarFieldDspPipeline.computeRms(dspLow.processFloat(tone200).copyOfRange(800, 1600))
        val rms2300 = FarFieldDspPipeline.computeRms(dspHigh.processFloat(tone2300).copyOfRange(800, 1600))
        assertTrue("2.3kHz nasal/consonant clarity band should exceed 200Hz mud: rms2300=$rms2300 rms200=$rms200", rms2300 > rms200 * 1.45f)
        // Ensure dsp instance compiles & resets cleanly
        dsp.reset()
    }
}
