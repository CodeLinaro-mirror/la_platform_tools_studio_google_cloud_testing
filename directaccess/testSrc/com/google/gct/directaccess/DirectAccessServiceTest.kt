/*
 * Copyright (C) 2026 The Android Open Source Project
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
package com.google.gct.directaccess

import com.android.adblib.testingutils.CoroutineTestUtils.runBlockingWithTimeout
import com.android.sdklib.deviceprovisioner.DeviceType
import com.android.tools.idea.adddevicedialog.FormFactors
import com.android.tools.idea.testing.disposable
import com.google.common.truth.Truth.assertThat
import com.google.gct.directaccess.provisioner.DeviceInfo
import com.google.gct.directaccess.provisioner.DeviceSelection
import com.google.gct.login2.LoginFeature
import com.google.gct.login2.LoginUsersRule
import com.google.services.firebase.FirebaseLoginFeature
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.ProjectRule
import com.intellij.testFramework.replaceService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class DirectAccessServiceTest {

  private val projectRule = ProjectRule()
  private val loginUsersRule = LoginUsersRule()

  @get:Rule val chain = RuleChain.outerRule(projectRule).around(loginUsersRule)

  private lateinit var mockAppService: DirectAccessApplicationService
  private val serviceScopes = mutableListOf<CoroutineScope>()

  @Before
  fun setUp() {
    loginUsersRule.setActiveUser("test@google.com", features = setOf(LoginFeature.feature<FirebaseLoginFeature>()))
    mockAppService = mock()
    ApplicationManager.getApplication().replaceService(DirectAccessApplicationService::class.java, mockAppService, projectRule.disposable)
  }

  @After
  fun tearDown() {
    serviceScopes.forEach { it.cancel() }
  }

  @Test
  fun defaultProjectDoesNotSelectCloudProjectOrConstructManager() = runBlockingWithTimeout {
    val defaultProject = mock<Project>()
    doReturn(true).whenever(defaultProject).isDefault

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    serviceScopes.add(scope)
    val service = DirectAccessService(defaultProject, scope)
    service.selectCloudProject("some-project")
    Disposer.dispose(service)

    verifyNoInteractions(mockAppService)
    assertThat(service.cloudProjectManager.value).isNull()
    assertThat(service.deviceSelectionListFlow.value).isEmpty()
  }

  @Test
  fun maybeApplyDefaultDevicesLatchesOnlyWhenSelectedOrDefaultPresent() {
    val persistentState = DirectAccessPersistentStateComponent(projectRule.project)
    projectRule.project.replaceService(DirectAccessPersistentStateComponent::class.java, persistentState, projectRule.disposable)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    serviceScopes.add(scope)
    val service = DirectAccessService(projectRule.project, scope)
    Disposer.register(projectRule.disposable, service)

    val nonDefault =
      DeviceInfo(
        id = "shiba",
        brand = "Google",
        name = "Pixel 8",
        labId = "google",
        manufacturer = "Google",
        codename = "shiba",
        api = 34,
        type = DeviceType.HANDHELD,
        formFactor = FormFactors.PHONE,
        screenX = 1080,
        screenY = 2400,
        screenDensity = 420,
        deviceAvailabilityEstimateSeconds = null,
        isDefault = false,
      )
    service.deviceSelectionListFlow.value = listOf(DeviceSelection(isSelected = false, deviceInfo = nonDefault))
    service.maybeApplyDefaultDevices()

    assertThat(persistentState.state.defaultDeviceApplied).isFalse()
    assertThat(service.deviceSelectionListFlow.value.single().isSelected).isFalse()

    val defaultDevice = nonDefault.copy(id = "husky", name = "Pixel 8 Pro", codename = "husky", isDefault = true)
    service.deviceSelectionListFlow.value =
      listOf(DeviceSelection(isSelected = false, deviceInfo = nonDefault), DeviceSelection(isSelected = false, deviceInfo = defaultDevice))
    service.maybeApplyDefaultDevices()

    assertThat(persistentState.state.defaultDeviceApplied).isTrue()
    assertThat(service.deviceSelectionListFlow.value.map { it.isSelected }).containsExactly(false, true).inOrder()

    persistentState.state.defaultDeviceApplied = false
    service.deviceSelectionListFlow.value = listOf(DeviceSelection(isSelected = true, deviceInfo = nonDefault))
    service.maybeApplyDefaultDevices()

    assertThat(persistentState.state.defaultDeviceApplied).isTrue()
    assertThat(service.deviceSelectionListFlow.value.single().isSelected).isTrue()
  }
}
