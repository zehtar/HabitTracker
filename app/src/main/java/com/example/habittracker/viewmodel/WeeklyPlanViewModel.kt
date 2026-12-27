package com.example.habittracker.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.habittracker.data.repository.WeeklyPlanCategoryDetails
import com.example.habittracker.data.repository.WeeklyPlanDetails
import com.example.habittracker.data.repository.WeeklyPlanRepository
import com.example.habittracker.data.repository.WeeklyPlanTargetInput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate

data class WeeklyPlanUiState(
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val isApproving: Boolean = false,
    val details: WeeklyPlanDetails? = null,
    val pendingReport: WeeklyPlanDetails? = null,
    val isReportVisible: Boolean = false,
    val isTestReport: Boolean = false,
    val error: String? = null
)

class WeeklyPlanViewModel(
    private val repository: WeeklyPlanRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(WeeklyPlanUiState())
    val uiState = _uiState.asStateFlow()

    private var hasLoaded = false

    fun loadPlan(force: Boolean = false) {
        if (hasLoaded && !force) return

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)

            runCatching {
                val monday = LocalDate.now().with(DayOfWeek.MONDAY)
                val plan = repository.getPlanForWeek(monday)
                val details = plan?.let { repository.getPlanDetails(it.id) }
                val pendingReport = repository.getPendingPreviousWeekReport()
                Pair(details, pendingReport)
            }.onSuccess { (details, pendingReport) ->
                hasLoaded = true
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    details = details,
                    pendingReport = pendingReport,
                    isReportVisible = pendingReport != null,
                    isTestReport = false,
                    error = null
                )
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = error.message ?: "Не удалось загрузить план"
                )
            }
        }
    }

    fun createPlan() {
        if (_uiState.value.isSaving || _uiState.value.details != null) return

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSaving = true, error = null)

            runCatching {
                val monday = LocalDate.now().with(DayOfWeek.MONDAY)
                val plan = repository.getOrCreateDraft(monday)
                repository.getPlanDetails(plan.id)
                    ?: throw IllegalStateException("Не удалось создать план недели")
            }.onSuccess { details ->
                _uiState.value = _uiState.value.copy(
                    isSaving = false,
                    details = details,
                    error = null
                )
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    isSaving = false,
                    error = error.message ?: "Не удалось создать план"
                )
            }
        }
    }

    fun saveCategoryTargets(
        category: WeeklyPlanCategoryDetails,
        targets: List<WeeklyPlanTargetInput>
    ) {
        if (_uiState.value.isSaving) return

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSaving = true, error = null)

            runCatching {
                repository.saveCategoryTargets(category.category.id, targets)
                val planId = _uiState.value.details?.plan?.id
                    ?: throw IllegalStateException("План недели не найден")
                repository.getPlanDetails(planId)
                    ?: throw IllegalStateException("Не удалось обновить план")
            }.onSuccess { details ->
                _uiState.value = _uiState.value.copy(
                    isSaving = false,
                    details = details,
                    error = null
                )
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    isSaving = false,
                    error = error.message ?: "Не удалось сохранить цели"
                )
            }
        }
    }

    fun reopenCurrentPlanForEditing() {
        val currentPlan = _uiState.value.details ?: return
        if (_uiState.value.isApproving || currentPlan.plan.status != WeeklyPlanRepository.APPROVED_STATUS) return

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isApproving = true, error = null)
            runCatching {
                repository.reopenPlanAsDraft(currentPlan.plan.id)
                repository.getPlanDetails(currentPlan.plan.id)
                    ?: throw IllegalStateException("Не удалось открыть план для редактирования")
            }.onSuccess { details ->
                _uiState.value = _uiState.value.copy(
                    isApproving = false,
                    details = details,
                    error = null
                )
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    isApproving = false,
                    error = error.message ?: "Не удалось открыть редактирование плана"
                )
            }
        }
    }

    fun dismissReport() {
        _uiState.value = _uiState.value.copy(isReportVisible = false)
    }

    fun finishTestWeek() {
        val currentPlan = _uiState.value.details ?: return
        if (currentPlan.plan.status != WeeklyPlanRepository.DRAFT_STATUS) return

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isApproving = true, error = null)
            runCatching {
                repository.getPlanReport(currentPlan.plan.id)
                    ?: throw IllegalStateException("Не удалось сформировать тестовый отчёт")
            }.onSuccess { report ->
                _uiState.value = _uiState.value.copy(
                    isApproving = false,
                    pendingReport = report,
                    isReportVisible = true,
                    isTestReport = true
                )
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    isApproving = false,
                    error = error.message ?: "Не удалось сформировать тестовый отчёт"
                )
            }
        }
    }

    fun finishTestReport() {
        _uiState.value = _uiState.value.copy(
            isReportVisible = false,
            pendingReport = null,
            isTestReport = false
        )
    }

    fun showReportAgain() {
        if (_uiState.value.pendingReport != null) {
            _uiState.value = _uiState.value.copy(isReportVisible = true)
        }
    }

    fun approveReport(note: String?, loadRating: String, selfAssessment: Int) {
        if (_uiState.value.isTestReport) {
            finishTestReport()
            return
        }
        val report = _uiState.value.pendingReport ?: return
        if (_uiState.value.isApproving) return

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isApproving = true, error = null)

            runCatching {
                repository.approvePlan(
                    weeklyPlanId = report.plan.id,
                    note = note,
                    loadRating = loadRating,
                    selfAssessment = selfAssessment
                )
                val currentMonday = LocalDate.now().with(DayOfWeek.MONDAY)
                val currentPlan = repository.getOrCreateDraft(currentMonday)
                repository.getPlanDetails(currentPlan.id)
            }.onSuccess { currentDetails ->
                _uiState.value = _uiState.value.copy(
                    isApproving = false,
                    details = currentDetails ?: _uiState.value.details,
                    pendingReport = null,
                    isReportVisible = false,
                    error = null
                )
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    isApproving = false,
                    error = error.message ?: "Не удалось утвердить итоги недели"
                )
            }
        }
    }

    fun dismissError() {
        _uiState.value = _uiState.value.copy(error = null)
    }
}
