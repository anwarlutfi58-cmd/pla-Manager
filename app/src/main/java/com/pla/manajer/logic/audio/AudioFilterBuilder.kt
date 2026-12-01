package com.pla.manajer.logic.audio

import com.pla.manajer.databinding.ActivityAudioEditorBinding

object AudioFilterBuilder {

    fun buildFilters(b: ActivityAudioEditorBinding, sourceSampleRate: Int, customEffectFilter: String): List<String> {
        val filters = mutableListOf<String>()

        if (b.cbTabSpeed.isChecked) {
            val tempo = (b.seekTempo.progress + 50) / 100f
            filters.add("atempo=$tempo")
            val semis = (b.seekPitch.progress - 50) / 10f
            if (semis != 0f) filters.add("rubberband=pitch=${Math.pow(2.0, semis / 12.0)}")
        }

        if (b.cbTabEq.isChecked) {
            val vol = b.seekVolume.progress / 100f
            if (vol != 1f) filters.add("volume=$vol")
            val eqFreqs = intArrayOf(31, 44, 60, 80, 150, 250, 360, 460, 700, 900, 1500, 2500, 4000, 6000, 8000, 12000)
            val eqBars = arrayOf(b.eq31, b.eq44, b.eq60, b.eq80, b.eq150, b.eq250, b.eq360, b.eq460, b.eq700, b.eq900, b.eq1500, b.eq2500, b.eq4000, b.eq6000, b.eq8000, b.eq12000)
            val eqStr = eqFreqs.mapIndexed { i, freq ->
                val gain = (eqBars[i].progress - 10) / 1f
                "equalizer=f=$freq:width_type=h:width=2:g=$gain"
            }.joinToString(",")
            if (eqStr.isNotEmpty()) filters.add(eqStr)
        }

        if (b.cbTabStereo.isChecked) {
            val pan = b.seekPanning.progress - 100
            if (pan != 0) filters.add("pan=stereo|c0=c0*${if (pan < 0) 1 + pan / 100f else 1f}|c1=c1*${if (pan > 0) 1 - pan / 100f else 1f}")
        }

        if (b.cbTabLoudness.isChecked) {
            if (b.cbNormalizeLufs.isChecked) filters.add("loudnorm=I=-14:LRA=11:TP=-1.5")
            if (b.cbNormalizePeak.isChecked) filters.add("loudnorm=I=-14:TP=-1.5:linear=true")
        }

        if (b.cbTabDinamika.isChecked && b.cbCompressor.isChecked) {
            val thresh = b.seekCompThreshold.progress - 50
            val ratio = b.seekCompRatio.progress / 10f + 1
            filters.add("acompressor=threshold=${thresh}dB:ratio=$ratio")
        }

        if (b.cbTabResample.isChecked) {
            filters.add("aresample=${b.spinnerResampleRate.selectedItem}")
        }

        if (b.cbTabVokal.isChecked) {
            if (b.cbChorus.isChecked) filters.add("chorus=0.7:0.9:55:0.4:0.25:2")
            if (b.cbDeEsser.isChecked) filters.add("highpass=f=6000,volume=0.5")
        }

        if (b.cbTabEfekSpesial.isChecked) {
            if (b.cbRobotVoice.isChecked) filters.add("aphaser=in_gain=0.4")
            if (b.cbChipmunk.isChecked) filters.add("asetrate=44100*1.5,atempo=0.667")
            if (b.cbDeepVoice.isChecked) filters.add("asetrate=44100*0.8,atempo=1.25")
            if (b.cbTelephone.isChecked) filters.add("highpass=f=300,lowpass=f=3000")
            if (b.cb8DAudio.isChecked) filters.add("apulsator=hz=0.125")
        }

        if (b.cbTabEchoReverb.isChecked) {
            val delay = b.seekEchoDelay.progress
            val feedback = b.seekEchoFeedback.progress / 100f
            if (delay > 0 && feedback > 0) filters.add("aecho=0.8:0.9:${delay / 1000f}:$feedback")
        }

        val fadeIn = b.seekFadeIn.progress
        val fadeOut = b.seekFadeOut.progress
        if (fadeIn > 0) filters.add("afade=t=in:st=0:d=$fadeIn")
        if (fadeOut > 0) filters.add("afade=t=out:st=9999:d=$fadeOut")

        if (b.cbNoiseReduction.isChecked) filters.add("afftdn=nf=-20")
        if (b.cbHighPass.isChecked) filters.add("highpass=f=80")

        if (customEffectFilter.isNotEmpty()) filters.add(customEffectFilter)
        return filters
    }

    fun buildMultibandFilterGraph(simpleFilters: List<String>, intensity: Int): String {
        val base = simpleFilters.joinToString(",")
        return if (base.isEmpty()) "anull[mb_out]" else "$base[mb_out]"
    }
}