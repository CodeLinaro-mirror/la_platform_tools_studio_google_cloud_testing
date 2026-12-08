/*
 * Copyright (C) 2022 The Android Open Source Project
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
package com.google.gct.directaccess.provisioner

import com.android.flags.junit.FlagRule
import com.android.sdklib.deviceprovisioner.DeviceType
import com.android.tools.idea.adddevicedialog.FormFactors
import com.android.tools.idea.flags.StudioFlags
import com.android.tools.idea.testing.AndroidProjectRule
import com.android.tools.idea.testing.flags.overrideForTest
import com.google.common.truth.Truth.assertThat
import com.google.gct.directaccess.CloudClientService
import com.google.gct.directaccess.DirectAccessDeprecationState
import com.google.gct.directaccess.DirectAccessServiceSetup
import com.google.gct.directaccess.TestUtils.androidDeviceCatalog
import com.google.gct.directaccess.TestUtils.androidDeviceCatalogWithMissingFields
import com.google.gct.login2.LoginUsersRule
import com.google.services.firebase.directaccess.client.CloudClient
import com.google.services.firebase.directaccess.client.api.AndroidDeviceCatalog
import com.google.services.firebase.directaccess.client.api.AutomationSupport
import com.google.services.firebase.directaccess.client.api.CatalogDevice
import com.google.services.firebase.directaccess.client.api.CatalogLabInfo
import com.google.services.firebase.directaccess.client.api.CatalogLifecycle
import com.google.services.firebase.directaccess.client.api.DeviceAvailability
import com.google.services.firebase.directaccess.client.api.DeviceStreamingSupport
import com.google.services.firebase.directaccess.client.api.ScreenMetrics
import com.google.services.firebase.directaccess.client.api.SupportedProduct
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.mockito.Mockito.doCallRealMethod
import org.mockito.Mockito.never
import org.mockito.Mockito.spy
import org.mockito.Mockito.verify
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class CatalogClientTest {
  @get:Rule val projectRule = AndroidProjectRule.inMemory()
  @get:Rule val loginRule = LoginUsersRule()
  @get:Rule val migrateToDdpFlagRule = FlagRule(StudioFlags.DIRECT_ACCESS_MIGRATE_TO_DDP, false)

  @Before
  fun setUp() {
    loginRule.setActiveUser("test@google.com")
  }

  private fun setupCloudClient(deviceCatalog: AndroidDeviceCatalog): CloudClient {
    val client: CloudClient = spy(CloudClient({ "mockToken" }, "catalogkey"))
    CloudClientService.instance().overrideClientForTest = client
    doCallRealMethod().whenever(client).getAvailableDevices(any(), anyOrNull())
    // Use "doReturn" vs "whenever/thenReturn" so we don't call the real method, which will throw.
    doReturn(deviceCatalog).whenever(client).getAndroidDeviceCatalogForEnvironment(any(), anyOrNull())
    return client
  }

  private fun setupDeviceRunCloudClient(catalogDevices: List<CatalogDevice>): CloudClient {
    val client: CloudClient = spy(CloudClient({ "mockToken" }, "catalogkey"))
    CloudClientService.instance().overrideClientForTest = client
    doCallRealMethod().whenever(client).getAvailableDeviceRunCatalogDevices(any(), anyOrNull())
    doReturn(catalogDevices).whenever(client).listDeviceRunCatalogDevices(any(), anyOrNull(), anyOrNull(), anyOrNull())
    return client
  }

  @After
  fun tearDown() {
    CloudClientService.instance().overrideClientForTest = null
  }

  @Test
  fun testCorrectDeviceTypeFromFormFactor() {
    val client = setupCloudClient(androidDeviceCatalog)

    val devices = CatalogClient.getAvailableDevices("testEndpoint", "testProject")

    assertThat(devices.size).isEqualTo(3)
    assertThat(devices[0].name).isEqualTo("Phone")
    assertThat(devices[0].type).isEqualTo(DeviceType.HANDHELD)
    assertThat(devices[0].api).isGreaterThan(25)
    assertThat(devices[1].name).isEqualTo("Watch")
    assertThat(devices[1].type).isEqualTo(DeviceType.WEAR)
    assertThat(devices[1].api).isGreaterThan(25)
    assertThat(devices[2].name).isEqualTo("Phone with EULA not approved")
    verify(client, never()).listDeviceRunCatalogDevices(any(), anyOrNull(), anyOrNull(), anyOrNull())
  }

  @Test
  fun testModelWithMissingInfoFilteredOut() {
    setupCloudClient(androidDeviceCatalogWithMissingFields)

    val devices = CatalogClient.getAvailableDevices("testEndpoint", "testProject")

    assertThat(devices.size).isEqualTo(2)
    assertThat(devices[0].name).isEqualTo("Phone")
    assertThat(devices[0].type).isEqualTo(DeviceType.HANDHELD)
    assertThat(devices[1].name).isEqualTo("Watch")
    assertThat(devices[1].type).isEqualTo(DeviceType.WEAR)
  }

  @Test
  fun testDeviceRunCatalogMappingAndFiltering() {
    val client =
      setupDeviceRunCloudClient(
        listOf(
          catalogDevice(
            id = "shiba-34",
            displayName = "Pixel 8",
            modelCode = "shiba",
            osVersion = "34",
            formFactor = CatalogDevice.FormFactor.PHONE,
            lifecycleState = CatalogLifecycle.State.PREVIEW,
          ),
          catalogDevice(
            id = "watch-33",
            displayName = "Google Watch",
            modelCode = "watch",
            osVersion = "33",
            formFactor = CatalogDevice.FormFactor.WEARABLE,
            lifecycleState = CatalogLifecycle.State.DEPRECATED,
          ),
          catalogDevice(
            id = "tablet-34",
            displayName = "Pixel Tablet",
            modelCode = "tangorpro",
            osVersion = "34",
            formFactor = CatalogDevice.FormFactor.TABLET,
            lifecycleState = CatalogLifecycle.State.ACTIVE,
          ),
          catalogDevice(
            id = "tv-33",
            displayName = "Android TV",
            modelCode = "sabrina",
            osVersion = "33",
            formFactor = CatalogDevice.FormFactor.TV,
          ),
          catalogDevice(
            id = "eula-phone-34",
            displayName = "Phone with EULA not approved",
            modelCode = "eula-phone",
            osVersion = "34",
            labInfo = CatalogLabInfo(displayName = "myLab", regionCode = "US"),
            accessDeniedReasons = listOf(CatalogDevice.AccessDeniedReason.EULA_NOT_ACCEPTED),
          ),
          // Filtered out: API < 26
          catalogDevice(id = "old-25", displayName = "Old Phone", modelCode = "old", osVersion = "25"),
          // Filtered out: automation only (no deviceStreaming)
          catalogDevice(
            id = "automation-34",
            displayName = "Automation Only",
            modelCode = "auto",
            osVersion = "34",
            supportedProducts = listOf(SupportedProduct(automation = AutomationSupport())),
          ),
          // Filtered out: CAPACITY_NONE
          catalogDevice(
            id = "no-cap-34",
            displayName = "No Capacity",
            modelCode = "nocap",
            osVersion = "34",
            capacity = DeviceAvailability.Capacity.CAPACITY_NONE,
          ),
          // Filtered out: minimumAndroidStudioVersion higher than current Studio build
          catalogDevice(
            id = "higher-as-34",
            displayName = "Higher AS",
            modelCode = "higheras",
            osVersion = "34",
            supportedProducts = listOf(SupportedProduct(deviceStreaming = DeviceStreamingSupport("999.9999.99"))),
          ),
          // Filtered out: unsupported accessDeniedReason
          catalogDevice(
            id = "denied-34",
            displayName = "Denied",
            modelCode = "denied",
            osVersion = "34",
            labInfo = CatalogLabInfo(displayName = "myOtherLab"),
            accessDeniedReasons = listOf(CatalogDevice.AccessDeniedReason.ACCESS_DENIED_REASON_UNSPECIFIED),
          ),
        )
      )

    val devices = CatalogClient.getDeviceRunCatalog("https://devicerun.googleapis.com/", "testProject")

    assertThat(devices.map { it.name })
      .containsExactly("Pixel 8", "Watch", "Pixel Tablet", "Android TV", "Phone with EULA not approved")
      .inOrder()
    assertThat(devices[0].id).isEqualTo("shiba")
    assertThat(devices[0].codename).isEqualTo("shiba")
    assertThat(devices[0].key).isEqualTo("shiba/34")
    assertThat(devices[0].brand).isEqualTo("Google")
    assertThat(devices[0].labId).isEqualTo("google")
    assertThat(devices[0].type).isEqualTo(DeviceType.HANDHELD)
    assertThat(devices[0].formFactor).isEqualTo(FormFactors.PHONE)
    assertThat(devices[0].tags).containsExactly("preview=34")
    assertThat(devices[0].deviceAvailabilityEstimateSeconds).isNull()

    assertThat(devices[1].type).isEqualTo(DeviceType.WEAR)
    assertThat(devices[1].formFactor).isEqualTo(FormFactors.WEAR)
    assertThat(devices[1].tags).containsExactly("deprecated=33")

    assertThat(devices[2].type).isEqualTo(DeviceType.HANDHELD)
    assertThat(devices[2].formFactor).isEqualTo(FormFactors.TABLET)
    assertThat(devices[2].tags).isEmpty()

    assertThat(devices[3].type).isEqualTo(DeviceType.TV)
    assertThat(devices[3].formFactor).isEqualTo(FormFactors.TV)

    assertThat(devices[4].labId).isEqualTo("mylab")
    assertThat(devices[4].accessStatus).containsExactly("EULA_NOT_ACCEPTED")

    verify(client, never()).getAndroidDeviceCatalogForEnvironment(any(), anyOrNull())
  }

  @Test
  fun testDeviceRunCatalogFiltersMissingFields() {
    setupDeviceRunCloudClient(
      listOf(
        catalogDevice(id = "valid-34", displayName = "Valid", modelCode = "valid", osVersion = "34"),
        catalogDevice(id = "no-screen-34", displayName = "No Screen", modelCode = "noscreen", osVersion = "34", primaryScreen = null),
        catalogDevice(
          id = "no-dpi-34",
          displayName = "No DPI",
          modelCode = "nodpi",
          osVersion = "34",
          primaryScreen = ScreenMetrics(densityDpi = null, widthPx = 100, heightPx = 200),
        ),
        catalogDevice(id = "no-name-34", displayName = null, modelCode = "noname", osVersion = "34"),
        catalogDevice(id = "no-code-34", displayName = "No Code", modelCode = null, osVersion = "34"),
      )
    )

    val devices = CatalogClient.getDeviceRunCatalog("https://devicerun.googleapis.com/", "testProject")

    assertThat(devices.map { it.name }).containsExactly("Valid")
  }

  @Test
  fun testDeviceRunCatalogRespectsShowOemLabDevicesFlag() {
    StudioFlags.SHOW_OEM_LAB_DEVICES.overrideForTest(false, projectRule.testRootDisposable)
    setupDeviceRunCloudClient(
      listOf(
        catalogDevice(id = "google-34", displayName = "Google Phone", modelCode = "shiba", osVersion = "34", labInfo = null),
        catalogDevice(
          id = "google-empty-lab-34",
          displayName = "Google Empty Lab",
          modelCode = "husky",
          osVersion = "34",
          labInfo = CatalogLabInfo(displayName = ""),
        ),
        catalogDevice(
          id = "oem-34",
          displayName = "OEM Phone",
          modelCode = "oem",
          osVersion = "34",
          labInfo = CatalogLabInfo(displayName = "Partner Lab"),
        ),
      )
    )

    val devices = CatalogClient.getDeviceRunCatalog("https://devicerun.googleapis.com/", "testProject")

    assertThat(devices.map { it.name }).containsExactly("Phone", "Empty Lab").inOrder()
  }

  @Test
  fun testDeviceRunCatalogWithNullProjectReturnsEmpty() {
    val client = setupDeviceRunCloudClient(listOf(catalogDevice(id = "shiba-34", displayName = "Pixel 8", modelCode = "shiba")))

    val devices = CatalogClient.getDeviceRunCatalog("https://devicerun.googleapis.com/", null)

    assertThat(devices).isEmpty()
    verify(client, never()).listDeviceRunCatalogDevices(any(), anyOrNull(), anyOrNull(), anyOrNull())
  }

  @Test
  fun testDeviceRunCatalogMinimumAndroidStudioVersion() {
    setupDeviceRunCloudClient(
      listOf(
        catalogDevice(
          id = "supported-34",
          displayName = "Supported Build",
          modelCode = "supported",
          supportedProducts = listOf(SupportedProduct(deviceStreaming = DeviceStreamingSupport("AI-252.28238.7.2523.14688667"))),
        ),
        catalogDevice(
          id = "malformed-34",
          displayName = "Malformed Build",
          modelCode = "malformed",
          supportedProducts = listOf(SupportedProduct(deviceStreaming = DeviceStreamingSupport("not-a-build-number"))),
        ),
        catalogDevice(
          id = "too-new-34",
          displayName = "Too New Build",
          modelCode = "toonew",
          supportedProducts = listOf(SupportedProduct(deviceStreaming = DeviceStreamingSupport("999.9999.99"))),
        ),
      )
    )

    val devices = CatalogClient.getDeviceRunCatalog("https://devicerun.googleapis.com/", "testProject")

    assertThat(devices.map { it.name }).containsExactly("Supported Build", "Malformed Build").inOrder()
  }

  @Test
  fun testServiceSetupRoutesCatalogEndpointByDdpFlag() {
    val deprecationState = mock<DirectAccessDeprecationState> { on { isServiceEnabledFlow } doReturn MutableStateFlow(true) }
    projectRule.replaceService(DirectAccessDeprecationState::class.java, deprecationState)
    val setup = DirectAccessServiceSetup()

    StudioFlags.DIRECT_ACCESS_MIGRATE_TO_DDP.overrideForTest(true, projectRule.testRootDisposable)
    StudioFlags.DEVICE_RUN_ENDPOINT.overrideForTest("staging-devicerun.sandbox.googleapis.com", projectRule.testRootDisposable)
    val ddpClient = setupDeviceRunCloudClient(listOf(catalogDevice(id = "shiba-34", displayName = "Pixel 8", modelCode = "shiba")))

    val ddpDevices = setup.getAccessibleDeviceInfoList("testProject")
    assertThat(ddpDevices.map { it.name }).containsExactly("Pixel 8")
    verify(ddpClient)
      .listDeviceRunCatalogDevices(eq("testProject"), eq("https://staging-devicerun.sandbox.googleapis.com/"), anyOrNull(), anyOrNull())

    StudioFlags.DIRECT_ACCESS_MIGRATE_TO_DDP.overrideForTest(false, projectRule.testRootDisposable)
    StudioFlags.DIRECT_ACCESS_ENDPOINT.overrideForTest("staging-testing.sandbox.googleapis.com", projectRule.testRootDisposable)
    val ftlClient = setupCloudClient(androidDeviceCatalog)

    val ftlDevices = setup.getAccessibleDeviceInfoList("testProject")
    assertThat(ftlDevices).hasSize(3)
    verify(ftlClient).getAndroidDeviceCatalogForEnvironment(eq("https://staging-testing.sandbox.googleapis.com/"), eq("testProject"))
  }

  private fun catalogDevice(
    id: String,
    displayName: String? = "Phone",
    manufacturer: String? = "Google",
    modelCode: String? = "oriole",
    osVersion: String? = "34",
    formFactor: CatalogDevice.FormFactor = CatalogDevice.FormFactor.PHONE,
    primaryScreen: ScreenMetrics? = ScreenMetrics(densityDpi = 300, widthPx = 100, heightPx = 200),
    supportedProducts: List<SupportedProduct> = listOf(SupportedProduct(deviceStreaming = DeviceStreamingSupport())),
    capacity: DeviceAvailability.Capacity = DeviceAvailability.Capacity.CAPACITY_HIGH,
    lifecycleState: CatalogLifecycle.State = CatalogLifecycle.State.ACTIVE,
    labInfo: CatalogLabInfo? = null,
    accessDeniedReasons: List<CatalogDevice.AccessDeniedReason> = emptyList(),
  ) =
    CatalogDevice(
      name = "projects/testProject/locations/global/devices/$id",
      displayName = displayName,
      manufacturer = manufacturer,
      modelCode = modelCode,
      platform = CatalogDevice.Platform.ANDROID,
      hardwareType = CatalogDevice.HardwareType.PHYSICAL,
      formFactor = formFactor,
      osVersion = osVersion,
      primaryScreen = primaryScreen,
      supportedProducts = supportedProducts,
      lifecycle = CatalogLifecycle(state = lifecycleState),
      availability = DeviceAvailability(capacity = capacity, available = DeviceAvailability.Availability.AVAILABILITY_HIGH),
      labInfo = labInfo,
      accessDeniedReasons = accessDeniedReasons,
    )
}
