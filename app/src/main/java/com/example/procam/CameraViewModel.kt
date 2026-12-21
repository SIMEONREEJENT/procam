package com.example.procam

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.procam.camera.CameraController
import com.example.procam.camera.CameraXController

class CameraViewModel(val camera: CameraController) : ViewModel() {
    override fun onCleared() {
        camera.release()
        (camera as? CameraXController)?.shutdownExecutors()
    }

    companion object {
        /** Manual dependency injection: the one place that picks the implementation. */
        val Factory = viewModelFactory {
            initializer { CameraViewModel(CameraXController(checkNotNull(this[APPLICATION_KEY]))) }
        }
    }
}
