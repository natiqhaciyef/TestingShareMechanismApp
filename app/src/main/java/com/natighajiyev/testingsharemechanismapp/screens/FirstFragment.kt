package com.natighajiyev.testingsharemechanismapp.screens

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.fragment.app.Fragment
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.FileProvider
import androidx.navigation.fragment.findNavController
import com.natighajiyev.testingsharemechanismapp.R
import com.natighajiyev.testingsharemechanismapp.databinding.FragmentFirstBinding
import com.natighajiyev.testingsharemechanismapp.manager.FileShareManager
import com.natighajiyev.testingsharemechanismapp.manager.FileShareManager.lottieJsonToFile
import java.io.File


class FirstFragment : Fragment() {
    private var _binding: FragmentFirstBinding? = null
    private val binding: FragmentFirstBinding
        get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? {
        _binding = FragmentFirstBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        with(binding) {
            buttonShare.setOnClickListener {
                share(requireContext())
            }
            buttonNavigate.setOnClickListener {
                findNavController().navigate(R.id.secondFragment)
            }
        }
    }

    fun share(context: Context) {
        val outputFile = File(context.cacheDir, "lottie_video.mp4")

        FileShareManager.renderLottieToFixed10sMp4(
            context = requireContext(),
            lottieResId = R.raw.card_checkout,
            outputFile = outputFile
        ) { file ->
            shareFile(context, file, FileShareManager.MIME_TYPE_VIDEO_ANY)
        }
    }

    fun shareFile(context: Context, file: File, mimeType: String) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.provider",
            file
        )

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share File"))
    }


}