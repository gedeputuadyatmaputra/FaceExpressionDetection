package com.skripsi.faceexpressiondetection.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.skripsi.faceexpressiondetection.databinding.ActivityMainBinding
import com.skripsi.faceexpressiondetection.detection.CameraActivity

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setAction()
    }

    private fun setAction() {
        binding.realtime.setOnClickListener {
            startActivity(Intent(this, CameraActivity::class.java))
        }

        binding.klasifikasi.setOnClickListener {
            startActivity(Intent(this,KlasifikasiActivity::class.java))
        }
    }
}
