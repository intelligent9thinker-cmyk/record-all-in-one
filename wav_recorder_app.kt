package com.example.wavrecorder

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {
    
    private lateinit var btnStartRecord: Button
    private lateinit var btnStopRecord: Button
    private lateinit var btnMerge: Button
    private lateinit var btnPlay: Button
    private lateinit var tvStatus: TextView
    
    private var audioRecord: AudioRecord? = null
    private var isRecording = false
    private var recordingThread: Thread? = null
    
    private var audioTrack: AudioTrack? = null
    private var isPlaying = false
    
    // Audio configuration
    private val sampleRate = 44100
    private val channelConfig = AudioFormat.CHANNEL_IN_MONO
    private val audioFormat = AudioFormat.ENCODING_PCM_16BIT
    private val bufferSize = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
    
    // File paths
    private val mainFileName = "main_recording.wav"
    private val tempFileName = "temp_recording.wav"
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        
        initializeViews()
        checkPermissions()
        setupListeners()
        updateStatus("Ready")
    }
    
    private fun initializeViews() {
        btnStartRecord = findViewById(R.id.btnStartRecord)
        btnStopRecord = findViewById(R.id.btnStopRecord)
        btnMerge = findViewById(R.id.btnMerge)
        btnPlay = findViewById(R.id.btnPlay)
        tvStatus = findViewById(R.id.tvStatus)
        
        btnStopRecord.isEnabled = false
        btnMerge.isEnabled = false
    }
    
    private fun setupListeners() {
        btnStartRecord.setOnClickListener {
            if (checkPermissions()) {
                startRecording()
            }
        }
        
        btnStopRecord.setOnClickListener {
            stopRecording()
        }
        
        btnMerge.setOnClickListener {
            mergeIntoMainFile()
        }
        
        btnPlay.setOnClickListener {
            if (isPlaying) {
                stopPlayback()
            } else {
                playMainFile()
            }
        }
    }
    
    private fun checkPermissions(): Boolean {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.RECORD_AUDIO),
                PERMISSION_REQUEST_CODE
            )
            return false
        }
        return true
    }
    
    private fun startRecording() {
        try {
            audioRecord = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                channelConfig,
                audioFormat,
                bufferSize
            )
            
            audioRecord?.startRecording()
            isRecording = true
            
            btnStartRecord.isEnabled = false
            btnStopRecord.isEnabled = true
            btnMerge.isEnabled = false
            btnPlay.isEnabled = false
            updateStatus("Recording...")
            
            recordingThread = thread {
                writeAudioDataToFile()
            }
            
        } catch (e: Exception) {
            showToast("Error starting recording: ${e.message}")
            updateStatus("Error")
        }
    }
    
    private fun stopRecording() {
        isRecording = false
        audioRecord?.stop()
        audioRecord?.release()
        audioRecord = null
        
        recordingThread?.join()
        
        runOnUiThread {
            btnStartRecord.isEnabled = true
            btnStopRecord.isEnabled = false
            btnMerge.isEnabled = true
            btnPlay.isEnabled = true
            updateStatus("Recording stopped. Ready to merge.")
        }
    }
    
    private fun writeAudioDataToFile() {
        val tempFile = File(getExternalFilesDir(null), tempFileName)
        val buffer = ByteArray(bufferSize)
        
        try {
            val outputStream = FileOutputStream(tempFile)
            val dataOutputStream = DataOutputStream(outputStream)
            
            // Write placeholder WAV header (will be updated later)
            writeWavHeader(dataOutputStream, 0)
            
            var totalBytesRecorded = 0
            
            while (isRecording) {
                val bytesRead = audioRecord?.read(buffer, 0, buffer.size) ?: 0
                if (bytesRead > 0) {
                    dataOutputStream.write(buffer, 0, bytesRead)
                    totalBytesRecorded += bytesRead
                }
            }
            
            dataOutputStream.close()
            
            // Update WAV header with correct size
            updateWavHeader(tempFile, totalBytesRecorded)
            
        } catch (e: Exception) {
            runOnUiThread {
                showToast("Error writing audio: ${e.message}")
                updateStatus("Error")
            }
        }
    }
    
    private fun writeWavHeader(out: DataOutputStream, dataSize: Int) {
        val totalSize = dataSize + 36
        val byteRate = sampleRate * 1 * 16 / 8 // 1 channel, 16 bit
        val blockAlign = 1 * 16 / 8
        
        out.writeBytes("RIFF")
        out.write(intToByteArray(totalSize), 0, 4)
        out.writeBytes("WAVE")
        out.writeBytes("fmt ")
        out.write(intToByteArray(16), 0, 4) // Subchunk1Size
        out.write(shortToByteArray(1.toShort()), 0, 2) // AudioFormat (PCM)
        out.write(shortToByteArray(1.toShort()), 0, 2) // NumChannels (mono)
        out.write(intToByteArray(sampleRate), 0, 4)
        out.write(intToByteArray(byteRate), 0, 4)
        out.write(shortToByteArray(blockAlign.toShort()), 0, 2)
        out.write(shortToByteArray(16.toShort()), 0, 2) // BitsPerSample
        out.writeBytes("data")
        out.write(intToByteArray(dataSize), 0, 4)
    }
    
    private fun updateWavHeader(file: File, dataSize: Int) {
        val randomAccessFile = RandomAccessFile(file, "rw")
        randomAccessFile.seek(4)
        randomAccessFile.write(intToByteArray(dataSize + 36))
        randomAccessFile.seek(40)
        randomAccessFile.write(intToByteArray(dataSize))
        randomAccessFile.close()
    }
    
    private fun mergeIntoMainFile() {
        thread {
            try {
                val tempFile = File(getExternalFilesDir(null), tempFileName)
                val mainFile = File(getExternalFilesDir(null), mainFileName)
                
                if (!tempFile.exists()) {
                    runOnUiThread {
                        showToast("No temporary recording found")
                        updateStatus("Error: No temp file")
                    }
                    return@thread
                }
                
                runOnUiThread { updateStatus("Merging...") }
                
                if (!mainFile.exists()) {
                    // First recording - just rename temp to main
                    tempFile.renameTo(mainFile)
                } else {
                    // Append temp recording to main file
                    appendWavFiles(mainFile, tempFile)
                    tempFile.delete()
                }
                
                runOnUiThread {
                    showToast("Merge complete!")
                    updateStatus("Merge complete. Ready to record.")
                    btnMerge.isEnabled = false
                }
                
            } catch (e: Exception) {
                runOnUiThread {
                    showToast("Error merging: ${e.message}")
                    updateStatus("Error merging")
                }
            }
        }
    }
    
    private fun appendWavFiles(mainFile: File, tempFile: File) {
        // Read main file data size
        val mainRaf = RandomAccessFile(mainFile, "r")
        mainRaf.seek(40)
        val mainDataSize = readLittleEndianInt(mainRaf)
        mainRaf.close()
        
        // Read temp file, skip 44-byte header
        val tempInputStream = FileInputStream(tempFile)
        tempInputStream.skip(44)
        
        // Append temp PCM data to main file
        val mainOutputStream = FileOutputStream(mainFile, true)
        val buffer = ByteArray(8192)
        var tempDataSize = 0
        var bytesRead: Int
        
        while (tempInputStream.read(buffer).also { bytesRead = it } != -1) {
            mainOutputStream.write(buffer, 0, bytesRead)
            tempDataSize += bytesRead
        }
        
        tempInputStream.close()
        mainOutputStream.close()
        
        // Update main file WAV header with new total size
        val newDataSize = mainDataSize + tempDataSize
        updateWavHeader(mainFile, newDataSize)
    }
    
    private fun readLittleEndianInt(raf: RandomAccessFile): Int {
        val bytes = ByteArray(4)
        raf.read(bytes)
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).int
    }
    
    private fun playMainFile() {
        val mainFile = File(getExternalFilesDir(null), mainFileName)
        
        if (!mainFile.exists()) {
            showToast("No main recording found")
            return
        }
        
        thread {
            try {
                runOnUiThread {
                    updateStatus("Playing...")
                    btnPlay.text = "Stop Playback"
                    isPlaying = true
                }
                
                val inputStream = FileInputStream(mainFile)
                inputStream.skip(44) // Skip WAV header
                
                val bufferSize = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                
                audioTrack = AudioTrack.Builder()
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferSize)
                    .build()
                
                audioTrack?.play()
                
                val buffer = ByteArray(bufferSize)
                var bytesRead: Int
                
                while (isPlaying && inputStream.read(buffer).also { bytesRead = it } != -1) {
                    audioTrack?.write(buffer, 0, bytesRead)
                }
                
                inputStream.close()
                audioTrack?.stop()
                audioTrack?.release()
                audioTrack = null
                
                runOnUiThread {
                    updateStatus("Playback finished")
                    btnPlay.text = "Play Main File"
                    isPlaying = false
                }
                
            } catch (e: Exception) {
                runOnUiThread {
                    showToast("Error playing: ${e.message}")
                    updateStatus("Playback error")
                    btnPlay.text = "Play Main File"
                    isPlaying = false
                }
            }
        }
    }
    
    private fun stopPlayback() {
        isPlaying = false
        audioTrack?.stop()
        audioTrack?.release()
        audioTrack = null
        btnPlay.text = "Play Main File"
        updateStatus("Playback stopped")
    }
    
    private fun intToByteArray(value: Int): ByteArray {
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
    }
    
    private fun shortToByteArray(value: Short): ByteArray {
        return ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(value).array()
    }
    
    private fun updateStatus(status: String) {
        runOnUiThread {
            tvStatus.text = "Status: $status"
        }
    }
    
    private fun showToast(message: String) {
        runOnUiThread {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }
    
    override fun onDestroy() {
        super.onDestroy()
        if (isRecording) {
            stopRecording()
        }
        if (isPlaying) {
            stopPlayback()
        }
    }
    
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSION_REQUEST_CODE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                showToast("Permission granted")
            } else {
                showToast("Permission denied")
            }
        }
    }
    
    companion object {
        private const val PERMISSION_REQUEST_CODE = 200
    }
}