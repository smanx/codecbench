package com.n1.codecbench.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.n1.codecbench.data.ReportRepository
import com.n1.codecbench.domain.RunReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ReportViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = ReportRepository(app)
    private val _report = MutableStateFlow<RunReport?>(null)
    val report: StateFlow<RunReport?> = _report.asStateFlow()
    private var loadedId: String? = null
    private var loading = false

    fun load(id: String) {
        if (loadedId == id && (_report.value != null || loading)) return
        loadedId = id
        loading = true
        _report.value = null
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { repo.load(id) }
            _report.value = r
            loading = false
        }
    }
}
