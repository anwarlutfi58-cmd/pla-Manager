package com.pla.manajer.logic.audio

import com.pla.manajer.data.audio.AudioFormatConfig
import com.pla.manajer.databinding.ActivityAudioEditorBinding

object AudioFilterBuilder {
    
    fun buildFilters(b: ActivityAudioEditorBinding, sourceSampleRate: Int, customEffectFilter: String): List<String> {
        val filters = mutableListOf<String>()
        
        // Speed & Pitch
        if (b.cbTabSpeed.isChecked) {
            val tempo = (b.seekTempo.progress + 50) / 100f
            val semis = (b.seekPitch.progress - 50) / 10f
            filters.add("atempo=$tempo")
            if (semis != 0f) filters.add("rubberband=pitch=${Math.pow(2.0, semis/12.0)}")
        }
        
        // Volume & EQ
        if (b.cbTabEq.isChecked) {
            val vol = b.seekVolume.progress / 100f
            if (vol != 1f) filters.add("volume=$vol")
            
            val eqStr = AudioFormatConfig.EQ_FREQUENCIES.mapIndexed { i, freq ->
                val gain = (b.eqBars[i].progress - 50) / 10f
                "equalizer=f=$freq:width_type=h:width=2:g=$gain"
            }.joinToString(",")
            if (eqStr.isNotEmpty()) filters.add(eqStr)
            
            val master = b.seekMaster.progress / 100f
            if (master != 1f) filters.add("volume=$master")
            val limiter = b.seekLimiter.progress / 100f
            if (limiter > 0) filters.add("alimiter=limit=${1.0 - limiter * 0.5}")
        }
        
        // Stereo
        if (b.cbTabStereo.isChecked) {
            val width = b.seekStereo.progress / 100f
            if (width != 1f) filters.add("stereotools=mlev=${1-width} slev=$width")
            val pan = b.seekPanning.progress - 100
            if (pan != 0) filters.add("pan=stereo|c0=c0*${if(pan<0) 1+pan/100f else 1f}|c1=c1*${if(pan>0) 1-pan/100f else 1f}")
        }
        
        // Loudness & Dynamics
        if (b.cbTabLoudness.isChecked) {
            if (b.cbNormalizeLufs.isChecked) filters.add("loudnorm=I=-14:LRA=11:TP=-1.5")
            if (b.cbNormalizePeak.isChecked) filters.add("loudnorm=I=-14:TP=-1.5:linear=true")
            if (b.cbAgc.isChecked) filters.add("agate=threshold=-20dB:ratio=4")
        }
        if (b.cbTabDinamika.isChecked && b.cbCompressor.isChecked) {
            val thresh = b.seekCompThreshold.progress - 50
            val ratio = b.seekCompRatio.progress / 10f + 1
            filters.add("acompressor=threshold=${thresh}dB:ratio=$ratio")
        }
        
        // Resample
        if (b.cbTabResample.isChecked) {
            val sr = b.spinnerSampleRate.selectedItem.toString()
            filters.add("aresample=$sr")
        }
        
        // Stereo Pro
        if (b.cbTabStereoPro.isChecked) {
            if (b.cbStereoEnhancer.isChecked) {
                val intensity = b.seekEnhancerIntensity.progress / 100f
                filters.add("stereotools=mlev=${1-intensity} slev=$intensity")
            }
            if (b.cbStereoWidener.isChecked) {
                val mid = b.seekWidenerMid.progress / 100f
                val side = b.seekWidenerSide.progress / 100f
                filters.add("stereotools=mlev=$mid slev=$side")
            }
        }
        
        // Vocal
        if (b.cbTabVokal.isChecked) {
            if (b.cbVocalDoubler.isChecked) filters.add("chorus=0.7:0.9:55:0.4:0.25:2")
            if (b.cbWhisper.isChecked) filters.add("highpass=f=300,lowpass=f=3000")
            if (b.cbBreathControl.isChecked) filters.add("agate=threshold=-40dB:ratio=2")
            if (b.cbDeEsser.isChecked) filters.add("highpass=f=6000,lowpass=f=8000,volume=0.5")
            if (b.cbChorus.isChecked) filters.add("chorus=0.7:0.9:55:0.4:0.25:2")
            val autoTune = b.seekAutoTune.progress / 100f
            if (autoTune > 0) filters.add("rubberband=pitch_semitones=${autoTune * 2}")
        }
        
        // Efek Spesial
        if (b.cbTabEfekSpesial.isChecked) {
            if (b.cbRobotVoice.isChecked) filters.add("aphaser=in_gain=0.4")
            if (b.cbChipmunk.isChecked) filters.add("atempo=1.5,asetrate=44100*1.5")
            if (b.cbDeepVoice.isChecked) filters.add("atempo=0.8,asetrate=44100*0.8")
            if (b.cbTelephone.isChecked) filters.add("highpass=f=300,lowpass=f=3000")
            if (b.cbRadio.isChecked) filters.add("highpass=f=200,lowpass=f=4000,acompressor=threshold=-20dB:ratio=4")
            if (b.cb8DAudio.isChecked) filters.add("apulsator=hz=0.125")
            if (b.cbTapeStop.isChecked) filters.add("atempo=0.1")
            if (b.cbVinylCrackle.isChecked) filters.add("aevalsrc=0.1*sin(2*PI*t*1000)+0.1*sin(2*PI*t*2000)")
        }
        
        // Echo & Reverb
        if (b.cbTabEchoReverb.isChecked) {
            val delay = b.seekEchoDelay.progress
            val feedback = b.seekEchoFeedback.progress / 100f
            if (delay > 0) filters.add("aecho=0.8:0.9:${delay/1000f}:$feedback")
            val room = b.seekReverbRoom.progress / 100f
            if (room > 0) filters.add("aecho=0.8:0.88:0.05:0.9")
        }
        
        // Fade
        val fadeIn = b.seekFadeIn.progress
        val fadeOut = b.seekFadeOut.progress
        if (fadeIn > 0) filters.add("afade=t=in:st=0:d=$fadeIn")
        if (fadeOut > 0) filters.add("afade=t=out:st=9999:d=$fadeOut")
        
        // Cleaning
        if (b.cbNoiseReduction.isChecked) filters.add("afftdn=nf=-20")
        if (b.cbHighPass.isChecked) filters.add("highpass=f=80")
        if (b.cbDeClick.isChecked) filters.add("adeclick")
        if (b.cbSilenceRemove.isChecked) filters.add("silenceremove=stop_periods=-1:stop_duration=1:stop_threshold=-50dB")
        
        if (customEffectFilter.isNotEmpty()) filters.add(customEffectFilter)
        return filters
    }
    
    fun buildMultibandFilterGraph(simpleFilters: List<String>, intensity: Int): String {
        val mbFilter = "amultiband=nbands=3:crossover=300|3000"
        return "${simpleFilters.joinToString(",")},$mbFilter[mb_out]"
    }
}