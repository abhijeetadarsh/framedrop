package com.example.framedrop

import android.Manifest
import android.content.SharedPreferences
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.util.Log
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageButton
import android.text.method.ScrollingMovementMethod
import android.widget.TextView
import android.widget.Toast
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import com.google.android.material.card.MaterialCardView
import com.google.android.material.progressindicator.LinearProgressIndicator
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.ByteArrayInputStream
import java.io.SequenceInputStream
import java.nio.ByteBuffer
import java.util.Collections
import java.util.Enumeration
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class ReceiveFragment : Fragment() {

    private lateinit var viewFinder: PreviewView
    private lateinit var btnBack: ImageButton
    private lateinit var statusText: TextView
    private lateinit var timerText: TextView
    private lateinit var progressCard: MaterialCardView
    private lateinit var fileNameText: TextView
    private lateinit var progressText: TextView
    private lateinit var incompleteGroups: TextView
    private lateinit var progressBar: LinearProgressIndicator
    private lateinit var scanningPulse: View

    private lateinit var cameraExecutor: ExecutorService
    private val receivedChunks = HashMap<Int, ByteArray>()
    private var totalBlocks = 0
    private lateinit var groupCounts: IntArray
    private var completedGroups = 0
    private var currentGroup = -1
    private var isFinished = false
    private var startTime: Long = 0
    private var isTimerRunning = false
    private val timerHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private val timerRunnable = object : Runnable {
        override fun run() {
            if (isTimerRunning) {
                val elapsed = System.currentTimeMillis() - startTime
                val seconds = elapsed / 1000.0
                timerText.text = String.format("%.1fs", seconds)
                timerHandler.postDelayed(this, 100)
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_receive, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        viewFinder = view.findViewById(R.id.viewFinder)
        btnBack = view.findViewById(R.id.btnBack)
        statusText = view.findViewById(R.id.statusText)
        timerText = view.findViewById(R.id.timerText)
        progressCard = view.findViewById(R.id.progressCard)
        fileNameText = view.findViewById(R.id.fileNameText)
        progressText = view.findViewById(R.id.progressText)
        incompleteGroups = view.findViewById(R.id.incompleteGroups)
        incompleteGroups.movementMethod = ScrollingMovementMethod.getInstance()
        progressBar = view.findViewById(R.id.progressBar)
        scanningPulse = view.findViewById(R.id.scanningPulse)

        cameraExecutor = Executors.newSingleThreadExecutor()

        // Keep screen on
        requireActivity().window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        btnBack.setOnClickListener {
            findNavController().navigateUp()
        }

        // Start scanning animation
        startScanningAnimation()

        if (allPermissionsGranted()) {
            startCamera()
        } else {
            requestPermissions(requiredPermissions(), REQUEST_CODE_PERMISSIONS)
        }
    }

    private fun startScanningAnimation() {
        // Animate scanning line up and down
        scanningPulse.animate()
            .translationY(280f)
            .setDuration(2000)
            .withEndAction {
                scanningPulse.animate()
                    .translationY(0f)
                    .setDuration(2000)
                    .withEndAction {
                        if (isAdded) startScanningAnimation()
                    }
                    .start()
            }
            .start()
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(requireContext())

        cameraProviderFuture.addListener({
            val cameraProvider: ProcessCameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(viewFinder.surfaceProvider)
            }

            val imageAnalyzer = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(
                            ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                        )
                        .build()
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor, RawQrAnalyzer(object : RawQrListener {
                        override fun onPacketReceived(rawData: ByteArray) {
                            handleIncomingPacket(rawData)
                        }
                    }))
                }

            try {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    viewLifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageAnalyzer
                )
            } catch (exc: Exception) {
                Log.e("CameraX", "Use case binding failed", exc)
            }
        }, ContextCompat.getMainExecutor(requireContext()))
    }

    @Synchronized
    private fun handleIncomingPacket(rawData: ByteArray) {
        if (isFinished) return

        if (rawData.size < 8) return
        val buffer = ByteBuffer.wrap(rawData)

        val blockId = buffer.int
        val total = buffer.int

        if (total !in 1..500000 || blockId !in 0 until total) return

        if (total != totalBlocks) {
            receivedChunks.clear()
            totalBlocks = total
            groupCounts = IntArray((total + GROUP_SIZE - 1) / GROUP_SIZE)
            completedGroups = 0
            currentGroup = -1
            isFinished = false

            isTimerRunning = false
            timerHandler.removeCallbacks(timerRunnable)

            activity?.runOnUiThread {
                progressBar.max = groupCounts.size
                progressBar.progress = 0
                progressCard.visibility = View.VISIBLE
                timerText.visibility = View.VISIBLE
                timerText.text = "0.0s"
                statusText.text = "Receiving file..."
                showIncompleteGroups()
            }
        }

        if (receivedChunks.isEmpty() && !isTimerRunning) {
            startTime = System.currentTimeMillis()
            isTimerRunning = true
            timerHandler.post(timerRunnable)
        }

        val group = blockId / GROUP_SIZE
        val size = minOf(GROUP_SIZE, total - group * GROUP_SIZE)
        val newChunk = !receivedChunks.containsKey(blockId)
        if (!newChunk && group == currentGroup) return
        currentGroup = group
        if (newChunk) {
            receivedChunks[blockId] = rawData.copyOfRange(8, rawData.size)
            groupCounts[group]++
        }
        val count = groupCounts[group]
        val justCompleted = newChunk && count == size
        if (justCompleted) completedGroups++

        activity?.runOnUiThread {
            fileNameText.text = getString(R.string.group_chunk_progress, group + 1, count, size)
            progressText.text = getString(R.string.groups_complete, completedGroups, groupCounts.size)
            progressBar.progress = completedGroups
            if (justCompleted) showIncompleteGroups()
        }

        if (receivedChunks.size == totalBlocks) {
            isFinished = true
            stopTimerAndSave()
        }
    }

    private fun showIncompleteGroups() {
        val ranges = mutableListOf<String>()
        var start = -1
        for (group in 0..groupCounts.size) {
            val incomplete = group < groupCounts.size &&
                groupCounts[group] < minOf(GROUP_SIZE, totalBlocks - group * GROUP_SIZE)
            if (incomplete && start == -1) start = group
            if (!incomplete && start >= 0) {
                ranges.add(if (start + 1 == group) group.toString() else "${start + 1}–$group")
                start = -1
            }
        }
        incompleteGroups.visibility = if (ranges.isEmpty()) View.GONE else View.VISIBLE
        incompleteGroups.text = getString(R.string.incomplete_groups, ranges.joinToString(", "))
    }

    private fun stopTimerAndSave() {
        isTimerRunning = false
        timerHandler.removeCallbacks(timerRunnable)
        val finalTime = (System.currentTimeMillis() - startTime) / 1000.0

        val host = activity ?: return
        val screen = view ?: return
        val prefs = host.getPreferences(Context.MODE_PRIVATE)
        val chunks = List(totalBlocks) { receivedChunks.getValue(it) }
        receivedChunks.clear()
        val started = startTime
        statusText.text = "Saving transfer…"
        cameraExecutor.execute {
            try {
                val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val root = File(downloads, "FrameDrop Received")
                val streams = Collections.enumeration(chunks)
                val inputs = object : Enumeration<ByteArrayInputStream> {
                    override fun hasMoreElements() = streams.hasMoreElements()
                    override fun nextElement() = ByteArrayInputStream(streams.nextElement())
                }
                val length = chunks.sumOf { it.size.toLong() }
                val saved = SequenceInputStream(inputs).use {
                    TransferStorage.save(it, length, root, host.cacheDir, started)
                }
                val sizeMb = length / 1024.0 / 1024.0
                val sizeStr = if (sizeMb < 1) "${length / 1024} KB" else String.format("%.1f MB", sizeMb)
                val relativePath = saved.relativeTo(root).path
                host.runOnUiThread {
                    saveToHistory(prefs, relativePath, String.format("%.1fs", finalTime), sizeStr)
                    if (view !== screen) return@runOnUiThread
                    statusText.text = "Transfer complete!"
                    fileNameText.text = saved.name
                    Toast.makeText(host, "Saved to FrameDrop Received/$relativePath", Toast.LENGTH_LONG).show()
                    screen.postDelayed({
                        if (view === screen) findNavController().navigateUp()
                    }, 2000)
                }
            } catch (e: Exception) {
                Log.e("Save", "Error saving transfer", e)
                host.runOnUiThread {
                    if (view === screen) statusText.text = "Couldn’t save transfer"
                }
            }
        }
    }

    private fun saveToHistory(sharedPref: SharedPreferences, fileName: String, timeTaken: String, size: String) {
        val editor = sharedPref.edit()

        val jsonString = sharedPref.getString("history_data", null)
        val jsonArray = if (jsonString != null) JSONArray(jsonString) else JSONArray()

        val obj = JSONObject()
        obj.put("fileName", fileName)
        obj.put("timeTaken", timeTaken)
        obj.put("size", size)
        obj.put("timestamp", System.currentTimeMillis())

        // Insert at beginning
        val newArray = JSONArray()
        newArray.put(obj)
        for (i in 0 until jsonArray.length()) {
            newArray.put(jsonArray.get(i))
        }

        editor.putString("history_data", newArray.toString())
        editor.apply()
    }

    private fun requiredPermissions() = if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
        arrayOf(Manifest.permission.CAMERA, Manifest.permission.WRITE_EXTERNAL_STORAGE)
    } else {
        arrayOf(Manifest.permission.CAMERA)
    }

    private fun allPermissionsGranted() = requiredPermissions().all {
        ContextCompat.checkSelfPermission(requireContext(), it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        if (requestCode == REQUEST_CODE_PERMISSIONS) {
            if (allPermissionsGranted()) {
                startCamera()
            } else {
                Toast.makeText(requireContext(), "Receive permissions required", Toast.LENGTH_SHORT).show()
                findNavController().navigateUp()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        // Clear keep screen on flag
        requireActivity().window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        cameraExecutor.shutdown()
        timerHandler.removeCallbacks(timerRunnable)
    }

    companion object {
        private const val GROUP_SIZE = 25
        private const val REQUEST_CODE_PERMISSIONS = 10
    }
}
