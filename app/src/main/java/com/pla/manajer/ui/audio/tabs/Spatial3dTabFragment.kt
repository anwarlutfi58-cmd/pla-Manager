package com.pla.manajer.ui.audio.tabs

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.pla.manajer.R

class Spatial3dTabFragment : Fragment() {
    
    interface OnSpatialSettingsChanged {
        fun onSpatialChanged(rotationHz: Float, intensity: Float, direction: String)
    }
    
    private var listener: OnSpatialSettingsChanged? = null
    private var rotationHz = 0.125f
    private var intensity = 50f
    private var direction = "Left-Right"
    // Saklar alat ini SENDIRI (aturan centang pengguna): dulu tab ini
    // TANPA saklar — begitu satu penggeser disentuh, filter apulsator
    // menempel ke SEMUA pratinjau dan ekspor sesudahnya dan tidak bisa
    // dimatikan lagi. Kini tidak dicentang = filter kosong sepenuhnya.
    private var spatialEnabled = false
    
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.tab_spatial_3d, container, false)
    }
    
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        
        val cbAktif = view.findViewById<android.widget.CheckBox>(R.id.cbSpatialAktif)
        cbAktif.setOnCheckedChangeListener { _, checked ->
            spatialEnabled = checked
            notifyChange()
        }

        val seekRotation = view.findViewById<SeekBar>(R.id.seekSpatialRotation)
        val tvRotation = view.findViewById<TextView>(R.id.tvSpatialRotationLabel)
        val seekIntensity = view.findViewById<SeekBar>(R.id.seekSpatialIntensity)
        val tvIntensity = view.findViewById<TextView>(R.id.tvSpatialIntensityLabel)
        val btnDirection = view.findViewById<android.widget.Button>(R.id.btnSpatialDirection)
        
        seekRotation.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                rotationHz = (progress + 10) / 100f
                tvRotation.text = "Kecepatan Rotasi: ${String.format("%.2f", rotationHz)} Hz"
                notifyChange()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        
        seekIntensity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                intensity = progress.toFloat()
                tvIntensity.text = "Intensitas Gerakan: ${progress}%"
                notifyChange()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        
        btnDirection.setOnClickListener {
            direction = if (direction == "Left-Right") "Up-Down" else "Left-Right"
            btnDirection.text = "Arah: $direction"
            notifyChange()
        }
    }
    
    private fun notifyChange() { listener?.onSpatialChanged(rotationHz, intensity, direction) }
    
    fun setListener(l: OnSpatialSettingsChanged) { listener = l }
    fun getCurrentFilter(): String {
        if (!spatialEnabled) return ""
        val hz = rotationHz.coerceIn(0.05f, 2f)
        val amp = intensity / 100f
        return "apulsator=hz=$hz:modulation_sine=1:amount=$amp"
    }
}