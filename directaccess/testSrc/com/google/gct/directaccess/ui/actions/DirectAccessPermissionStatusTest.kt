/*
 * Copyright (C) 2023 The Android Open Source Project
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
package com.google.gct.directaccess.ui.actions

import com.android.tools.idea.flags.StudioFlags
import com.android.tools.idea.testing.flags.overrideForTest
import com.google.common.truth.Truth.assertThat
import com.google.gct.directaccess.ADMIN_PERMISSIONS_SET
import com.google.gct.directaccess.CloudClientService
import com.google.gct.directaccess.CloudProjectEntry
import com.google.gct.directaccess.DDP_ADMIN_PERMISSIONS_SET
import com.google.gct.directaccess.DDP_FULL_PERMISSIONS_SET
import com.google.gct.directaccess.DDP_VIEWER_PERMISSIONS_SET
import com.google.gct.directaccess.DEVICE_RUN_DEVICES_LIST
import com.google.gct.directaccess.DirectAccessPermissionStatus
import com.google.gct.directaccess.DirectAccessPermissionStatus.Companion.checkDirectAccessPermission
import com.google.gct.directaccess.DirectAccessPermissionStatus.Companion.parseFrom
import com.google.gct.directaccess.DirectAccessPermissionStatus.Full
import com.google.gct.directaccess.DirectAccessPermissionStatus.MissingServiceUse
import com.google.gct.directaccess.DirectAccessPermissionStatus.None
import com.google.gct.directaccess.DirectAccessPermissionStatus.Unknown
import com.google.gct.directaccess.DirectAccessPermissionStatus.Viewer
import com.google.gct.directaccess.ENV_CATALOG_GET
import com.google.gct.directaccess.FULL_PERMISSIONS_SET
import com.google.gct.directaccess.NEW_ADMIN_PERMISSIONS_SET
import com.google.gct.directaccess.NEW_DEVICE_SESSION_CANCEL
import com.google.gct.directaccess.NEW_DEVICE_SESSION_CREATE
import com.google.gct.directaccess.NEW_DEVICE_SESSION_GET
import com.google.gct.directaccess.NEW_DEVICE_SESSION_LIST
import com.google.gct.directaccess.NEW_DEVICE_SESSION_UPDATE
import com.google.gct.directaccess.NEW_DEVICE_SESSION_USE
import com.google.gct.directaccess.NEW_FULL_PERMISSIONS_SET
import com.google.gct.directaccess.NEW_VIEWER_PERMISSIONS_SET
import com.google.gct.directaccess.SERVICES_USE
import com.google.gct.directaccess.VIEWER_PERMISSIONS_SET
import com.google.gct.directaccess.fullPermissionsSet
import com.google.services.firebase.directaccess.client.CloudClient
import com.intellij.openapi.application.ApplicationManager
import com.intellij.testFramework.ApplicationRule
import com.intellij.testFramework.DisposableRule
import com.intellij.testFramework.replaceService
import java.io.IOException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class DirectAccessPermissionStatusTest {

  private val applicationRule = ApplicationRule()
  private val disposableRule = DisposableRule()

  @get:Rule val ruleChain: RuleChain = RuleChain.outerRule(applicationRule).around(disposableRule)

  @Test
  fun testFullPermissions() {
    val permissions = parseFrom(FULL_PERMISSIONS_SET, false)
    assertThat(permissions).isInstanceOf(Full::class.java)
    assertThat(permissions.missingPermissions).isEqualTo(emptySet<String>())
  }

  @Test
  fun testNewFullPermissions() {
    for ((isDdpMigrationEnabled, fullPermissions) in listOf(false to NEW_FULL_PERMISSIONS_SET, true to DDP_FULL_PERMISSIONS_SET)) {
      StudioFlags.DIRECT_ACCESS_MIGRATE_TO_DDP.overrideForTest(isDdpMigrationEnabled, disposableRule.disposable)
      val permissions = parseFrom(fullPermissions, true)
      assertThat(permissions).isInstanceOf(Full::class.java)
      assertThat(permissions.missingPermissions).isEqualTo(emptySet<String>())
    }
  }

  @Test
  fun testViewerPermissions() {
    val permissions = parseFrom(VIEWER_PERMISSIONS_SET + SERVICES_USE, false)
    assertThat(permissions).isInstanceOf(Viewer::class.java)
    assertThat(permissions.missingPermissions).isEqualTo(ADMIN_PERMISSIONS_SET - VIEWER_PERMISSIONS_SET)
  }

  @Test
  fun testNewViewerPermissions() {
    val cases =
      listOf(
        Triple(false, NEW_VIEWER_PERMISSIONS_SET, NEW_ADMIN_PERMISSIONS_SET),
        Triple(true, DDP_VIEWER_PERMISSIONS_SET, DDP_ADMIN_PERMISSIONS_SET),
      )
    for ((isDdpMigrationEnabled, viewerPermissions, adminPermissions) in cases) {
      StudioFlags.DIRECT_ACCESS_MIGRATE_TO_DDP.overrideForTest(isDdpMigrationEnabled, disposableRule.disposable)
      val permissions = parseFrom(viewerPermissions + SERVICES_USE, true)
      assertThat(permissions).isInstanceOf(Viewer::class.java)
      assertThat(permissions.missingPermissions).isEqualTo(adminPermissions - viewerPermissions)
    }
  }

  @Test
  fun testMissingServiceUseWhenServiceUsageMissing() {
    val permissions = parseFrom(ADMIN_PERMISSIONS_SET, false)
    assertThat(permissions).isInstanceOf(MissingServiceUse::class.java)
    assertThat(permissions.missingPermissions).isEqualTo(setOf(SERVICES_USE))
  }

  @Test
  fun testNewMissingServiceUseWhenServiceUsageMissing() {
    for ((isDdpMigrationEnabled, adminPermissions) in listOf(false to NEW_ADMIN_PERMISSIONS_SET, true to DDP_ADMIN_PERMISSIONS_SET)) {
      StudioFlags.DIRECT_ACCESS_MIGRATE_TO_DDP.overrideForTest(isDdpMigrationEnabled, disposableRule.disposable)
      val permissions = parseFrom(adminPermissions, true)
      assertThat(permissions).isInstanceOf(MissingServiceUse::class.java)
      assertThat(permissions.missingPermissions).isEqualTo(setOf(SERVICES_USE))
    }
  }

  @Test
  fun testNoneWhenNoPermissionsExist() {
    val permissions = parseFrom(emptySet(), false)
    assertThat(permissions).isInstanceOf(None::class.java)
    assertThat(permissions.missingPermissions).isEqualTo(FULL_PERMISSIONS_SET)
  }

  @Test
  fun testNewNoneWhenNoPermissionsExist() {
    for ((isDdpMigrationEnabled, fullPermissions) in listOf(false to NEW_FULL_PERMISSIONS_SET, true to DDP_FULL_PERMISSIONS_SET)) {
      StudioFlags.DIRECT_ACCESS_MIGRATE_TO_DDP.overrideForTest(isDdpMigrationEnabled, disposableRule.disposable)
      val permissions = parseFrom(emptySet(), true)
      assertThat(permissions).isInstanceOf(None::class.java)
      assertThat(permissions.missingPermissions).isEqualTo(fullPermissions)
    }
  }

  @Test
  fun testNewNoneWhenOnlyServiceUsageExists() {
    for ((isDdpMigrationEnabled, adminPermissions) in listOf(false to NEW_ADMIN_PERMISSIONS_SET, true to DDP_ADMIN_PERMISSIONS_SET)) {
      StudioFlags.DIRECT_ACCESS_MIGRATE_TO_DDP.overrideForTest(isDdpMigrationEnabled, disposableRule.disposable)
      val permissions = parseFrom(setOf(SERVICES_USE), true)
      assertThat(permissions).isInstanceOf(None::class.java)
      assertThat(permissions.missingPermissions).isEqualTo(adminPermissions)
    }
  }

  @Test
  fun testUnknownPermissionWhenMixOfPermissions() {
    val permissions = parseFrom(FULL_PERMISSIONS_SET - VIEWER_PERMISSIONS_SET + SERVICES_USE, false)
    assertThat(permissions).isInstanceOf(Unknown::class.java)
    assertThat(permissions.missingPermissions).isEqualTo(VIEWER_PERMISSIONS_SET - SERVICES_USE)
  }

  @Test
  fun testUnknownPermissionWithNewFullPermissions() {
    val cases =
      listOf(
        Triple(false, NEW_FULL_PERMISSIONS_SET, NEW_VIEWER_PERMISSIONS_SET),
        Triple(true, DDP_FULL_PERMISSIONS_SET, DDP_VIEWER_PERMISSIONS_SET),
      )
    for ((isDdpMigrationEnabled, fullPermissions, viewerPermissions) in cases) {
      StudioFlags.DIRECT_ACCESS_MIGRATE_TO_DDP.overrideForTest(isDdpMigrationEnabled, disposableRule.disposable)
      val permissions = parseFrom(fullPermissions - viewerPermissions, true)
      assertThat(permissions).isInstanceOf(Unknown::class.java)
      assertThat(permissions.missingPermissions).isEqualTo(viewerPermissions)
    }
  }

  @Test
  fun testNewPermissionSetsSelectCatalogPermissionByDdpFlag() {
    for (isDdpMigrationEnabled in listOf(false, true)) {
      val catalogPermission = if (isDdpMigrationEnabled) DEVICE_RUN_DEVICES_LIST else ENV_CATALOG_GET
      val viewerPermissions = if (isDdpMigrationEnabled) DDP_VIEWER_PERMISSIONS_SET else NEW_VIEWER_PERMISSIONS_SET
      val adminPermissions = if (isDdpMigrationEnabled) DDP_ADMIN_PERMISSIONS_SET else NEW_ADMIN_PERMISSIONS_SET
      val fullPermissions = if (isDdpMigrationEnabled) DDP_FULL_PERMISSIONS_SET else NEW_FULL_PERMISSIONS_SET
      assertThat(viewerPermissions).containsExactly(catalogPermission, NEW_DEVICE_SESSION_GET, NEW_DEVICE_SESSION_LIST)
      assertThat(adminPermissions)
        .containsExactly(
          catalogPermission,
          NEW_DEVICE_SESSION_GET,
          NEW_DEVICE_SESSION_LIST,
          NEW_DEVICE_SESSION_CREATE,
          NEW_DEVICE_SESSION_UPDATE,
          NEW_DEVICE_SESSION_CANCEL,
          NEW_DEVICE_SESSION_USE,
        )
      assertThat(fullPermissions)
        .containsExactly(
          SERVICES_USE,
          catalogPermission,
          NEW_DEVICE_SESSION_GET,
          NEW_DEVICE_SESSION_LIST,
          NEW_DEVICE_SESSION_CREATE,
          NEW_DEVICE_SESSION_UPDATE,
          NEW_DEVICE_SESSION_CANCEL,
          NEW_DEVICE_SESSION_USE,
        )
        .inOrder()
      StudioFlags.DIRECT_ACCESS_MIGRATE_TO_DDP.overrideForTest(isDdpMigrationEnabled, disposableRule.disposable)
      assertThat(fullPermissionsSet(isDefaultApiEnabled = true)).containsExactlyElementsIn(fullPermissions).inOrder()
      assertThat(fullPermissionsSet(isDefaultApiEnabled = false)).isEqualTo(FULL_PERMISSIONS_SET)
    }

    assertThat(FULL_PERMISSIONS_SET).doesNotContain(DEVICE_RUN_DEVICES_LIST)
  }

  @Test
  fun testMissingCatalogPermissionDoesNotAcceptOtherCatalogPermission() {
    StudioFlags.DIRECT_ACCESS_MIGRATE_TO_DDP.overrideForTest(true, disposableRule.disposable)
    val ddpStatus = parseFrom(NEW_FULL_PERMISSIONS_SET, true)
    assertThat(ddpStatus).isInstanceOf(Unknown::class.java)
    assertThat(ddpStatus.missingPermissions).containsExactly("devicerun.devices.list")

    StudioFlags.DIRECT_ACCESS_MIGRATE_TO_DDP.overrideForTest(false, disposableRule.disposable)
    val ftlStatus = parseFrom(DDP_FULL_PERMISSIONS_SET, true)
    assertThat(ftlStatus).isInstanceOf(Unknown::class.java)
    assertThat(ftlStatus.missingPermissions).containsExactly(ENV_CATALOG_GET)
  }

  @Test
  fun testNoneWhenOnlyOtherCatalogPermissionExists() {
    StudioFlags.DIRECT_ACCESS_MIGRATE_TO_DDP.overrideForTest(true, disposableRule.disposable)
    val ddpStatus = parseFrom(setOf(ENV_CATALOG_GET), true)
    assertThat(ddpStatus).isInstanceOf(None::class.java)
    assertThat(ddpStatus.missingPermissions).isEqualTo(DDP_FULL_PERMISSIONS_SET)

    StudioFlags.DIRECT_ACCESS_MIGRATE_TO_DDP.overrideForTest(false, disposableRule.disposable)
    val ftlStatus = parseFrom(setOf(DEVICE_RUN_DEVICES_LIST), true)
    assertThat(ftlStatus).isInstanceOf(None::class.java)
    assertThat(ftlStatus.missingPermissions).isEqualTo(NEW_FULL_PERMISSIONS_SET)
  }

  @Test
  fun testCheckDirectAccessPermissionRetriesWithoutUserProjectOnFailure() {
    val mockClientService = replaceCloudClientService()
    for ((isDdpMigrationEnabled, expectedPermissions) in listOf(false to NEW_FULL_PERMISSIONS_SET, true to DDP_FULL_PERMISSIONS_SET)) {
      val status =
        mockClientService.checkAndVerifyBothAttempts(isDdpMigrationEnabled, expectedPermissions) {
          whenever(testIamPermissions("project", expectedPermissions, true)).thenAnswer {
            throw IOException("Cloud Resource Manager API disabled")
          }
          whenever(testIamPermissions("project", expectedPermissions, false)).thenReturn(expectedPermissions.toList())
        }
      assertThat(status).isInstanceOf(Full::class.java)
    }

    val nullResponseStatus =
      mockClientService.checkAndVerifyBothAttempts(isDdpMigrationEnabled = true, DDP_FULL_PERMISSIONS_SET) {
        whenever(testIamPermissions("project", DDP_FULL_PERMISSIONS_SET, true)).thenReturn(null)
        whenever(testIamPermissions("project", DDP_FULL_PERMISSIONS_SET, false)).thenReturn(DDP_FULL_PERMISSIONS_SET.toList())
      }
    assertThat(nullResponseStatus).isInstanceOf(Full::class.java)
  }

  @Test
  fun testCheckDirectAccessPermissionReturnsNoneWhenBothAttemptsFail() {
    val mockClientService = replaceCloudClientService()
    for ((isDdpMigrationEnabled, expectedPermissions) in listOf(false to NEW_FULL_PERMISSIONS_SET, true to DDP_FULL_PERMISSIONS_SET)) {
      val status =
        mockClientService.checkAndVerifyBothAttempts(isDdpMigrationEnabled, expectedPermissions) {
          whenever(testIamPermissions(eq("project"), eq(expectedPermissions), any())).thenAnswer { throw IOException("Network failure") }
        }
      assertThat(status).isInstanceOf(None::class.java)
      assertThat(status.missingPermissions).isEqualTo(expectedPermissions)
    }
  }

  private fun replaceCloudClientService(): CloudClientService =
    mock<CloudClientService>().also {
      ApplicationManager.getApplication().replaceService(CloudClientService::class.java, it, disposableRule.disposable)
    }

  private fun CloudClientService.checkAndVerifyBothAttempts(
    isDdpMigrationEnabled: Boolean,
    expectedPermissions: Set<String>,
    stub: CloudClient.() -> Unit,
  ): DirectAccessPermissionStatus {
    StudioFlags.DIRECT_ACCESS_MIGRATE_TO_DDP.overrideForTest(isDdpMigrationEnabled, disposableRule.disposable)
    val mockClient = mock<CloudClient>().apply(stub)
    whenever(client).thenReturn(mockClient)
    return checkDirectAccessPermission(CloudProjectEntry("user", "project"), isDefaultApiEnabled = true).also {
      verify(mockClient).testIamPermissions("project", expectedPermissions, true)
      verify(mockClient).testIamPermissions("project", expectedPermissions, false)
    }
  }
}
