package com.example.habittracker.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.habittracker.data.database.entity.WeeklyPlanEntity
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
    val unfinished: List<WeeklyPlanEntity> = emptyList(),
    val report: WeeklyPlanDetails? = null,
    val preview: Boolean = false,
    val error: String? = null
)

class WeeklyPlanViewModel(
    private val repository: WeeklyPlanRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(WeeklyPlanUiState())
    val uiState = _uiState.asStateFlow()

    private var loadedMonday: LocalDate? = null

    fun loadPlan(force: Boolean = false) {
        val monday = LocalDate.now().with(DayOfWeek.MONDAY)
        if (!force && loadedMonday == monday) return
        val changedWeek = loadedMonday != null && loadedMonday != monday

        viewModelScope.launch {
            _uiState.value = if (changedWeek) WeeklyPlanUiState()
                else _uiState.value.copy(isLoading = true, error = null)

            runCatching {
                val plan = repository.getPlanForWeek(monday)
                val details = plan?.let { repository.getPlanDetails(it.id) }
                val unfinished = repository.getPendingWeeks(monday)
                val report = unfinished.firstOrNull()?.let { repository.getPlanReport(it.id) }
                Triple(details, unfinished, report)
            }.onSuccess { (details, unfinished, report) ->
                loadedMonday = monday
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    details = details,
                    unfinished = unfinished,
                    report = report,
                    preview = false,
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
        val current = _uiState.value
        if (current.isSaving || current.details?.categories?.isNotEmpty() == true) return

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
        _uiState.value = _uiState.value.copy(report = null, preview = false)
    }

    fun previewWeek() {
        val current = _uiState.value.details ?: return
        openReport(current.plan, preview = true)
    }

    fun openUnfinished(plan: WeeklyPlanEntity) {
        if (plan in _uiState.value.unfinished) openReport(plan, preview = false)
    }

    private fun openReport(plan: WeeklyPlanEntity, preview: Boolean) {
        val current = _uiState.value
        if (current.isSaving || current.isApproving || plan.status != WeeklyPlanRepository.DRAFT_STATUS) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isApproving = true, error = null)
            runCatching {
                repository.getPlanReport(plan.id)?.takeIf { it.plan.status == WeeklyPlanRepository.DRAFT_STATUS }
                    ?: error("Черновик больше недоступен")
            }.onSuccess { report ->
                _uiState.value = _uiState.value.copy(isApproving = false, report = report, preview = preview)
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(isApproving = false, error = error.message)
            }
        }
    }

    fun approveReport(note: String?, selfAssessment: Int) {
        val state = _uiState.value
        val report = state.report ?: return
        if (state.preview || state.isApproving || report.plan !in state.unfinished) return

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isApproving = true, error = null)

            runCatching {
                repository.approvePlan(
                    weeklyPlanId = report.plan.id,
                    note = note,
                    selfAssessment = selfAssessment
                )
            }.onSuccess {
                _uiState.value = _uiState.value.copy(
                    isApproving = false,
                    unfinished = _uiState.value.unfinished.filterNot { it.id == report.plan.id },
                    report = null,
                    error = null
                )
                // A failure to create this week's draft must not invite a second approval.
                if (_uiState.value.details == null) createPlan()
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
