/*
 * Copyright 2025-2026 AxionOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.axdynamicbar.domain

import android.os.UserHandle
import com.axion.applocker.AxAppLockerHelper
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.statusbar.chips.ui.model.MultipleOngoingActivityChipsModel
import com.android.systemui.statusbar.chips.ui.viewmodel.OngoingActivityChipsRefiner
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@SysUISingleton
class AxDynamicBarChipsRefiner @Inject constructor(
    private val settings: AxDynamicBarSettings,
    private val appLocker: AxAppLockerHelper,
) : OngoingActivityChipsRefiner {

    private val _chipsFlow = MutableStateFlow(MultipleOngoingActivityChipsModel())
    val chipsFlow: StateFlow<MultipleOngoingActivityChipsModel> = _chipsFlow.asStateFlow()

    private var lastInput: MultipleOngoingActivityChipsModel? = null

    init {
        // Re-filter when an app is locked or unlocked, so the pill updates right away.
        appLocker.addRefreshListener { lastInput?.let { _chipsFlow.value = withoutLockedApps(it) } }
    }

    override fun transform(input: MultipleOngoingActivityChipsModel): MultipleOngoingActivityChipsModel {
        lastInput = input
        val visible = withoutLockedApps(input)
        _chipsFlow.value = visible
        if (!settings.isEnabled.value) return visible

        return visible.copy(
            active = visible.active.map { chip -> chip.copy(isHidden = true) },
        )
    }

    /** Leaves out chips from apps locked by the sandbox, so their live info stays private. */
    private fun withoutLockedApps(
        input: MultipleOngoingActivityChipsModel,
    ): MultipleOngoingActivityChipsModel =
        input.copy(active = input.active.filterNot { isLockedApp(it.managingPackageName, it.notificationKey) })

    private fun isLockedApp(managingPackage: String?, notificationKey: String?): Boolean {
        // Notification keys look like "userId|package|id|tag|uid".
        val parts = notificationKey?.split("|")
        val packageName = managingPackage ?: parts?.getOrNull(1) ?: return false
        val userId = parts?.getOrNull(0)?.toIntOrNull() ?: UserHandle.USER_SYSTEM
        return try {
            appLocker.needsAuth(packageName, userId)
        } catch (e: RuntimeException) {
            false
        }
    }
}
