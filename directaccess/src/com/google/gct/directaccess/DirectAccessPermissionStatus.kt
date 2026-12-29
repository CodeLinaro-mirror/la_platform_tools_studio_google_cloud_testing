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
package com.google.gct.directaccess

import com.android.tools.idea.flags.StudioFlags
import com.google.common.annotations.VisibleForTesting
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import java.io.IOException

const val SERVICES_USE = "serviceusage.services.use"
const val ENV_CATALOG_GET = "cloudtestservice.environmentcatalog.get"
const val DEVICE_SESSION_GET = "cloudtestservice.devicesession.get"
const val DEVICE_SESSION_LIST = "cloudtestservice.devicesession.list"
const val DEVICE_SESSION_CREATE = "cloudtestservice.devicesession.create"
const val DEVICE_SESSION_UPDATE = "cloudtestservice.devicesession.update"
const val DEVICE_SESSION_CANCEL = "cloudtestservice.devicesession.cancel"
const val DEVICE_SESSION_USE = "cloudtestservice.devicesession.use"

const val NEW_DEVICE_SESSION_CANCEL = "devicestreaming.googleapis.com/deviceSessions.cancel"
const val NEW_DEVICE_SESSION_CREATE = "devicestreaming.googleapis.com/deviceSessions.create"
const val NEW_DEVICE_SESSION_UPDATE = "devicestreaming.googleapis.com/deviceSessions.update"
const val NEW_DEVICE_SESSION_USE = "devicestreaming.googleapis.com/deviceSessions.use"
const val NEW_DEVICE_SESSION_GET = "devicestreaming.googleapis.com/deviceSessions.get"
const val NEW_DEVICE_SESSION_LIST = "devicestreaming.googleapis.com/deviceSessions.list"
const val DEVICE_RUN_DEVICES_LIST = "devicerun.devices.list"

private val NEW_VIEWER_SESSION_PERMISSIONS = setOf(NEW_DEVICE_SESSION_GET, NEW_DEVICE_SESSION_LIST)
private val NEW_ADMIN_ONLY_SESSION_PERMISSIONS =
  setOf(NEW_DEVICE_SESSION_CREATE, NEW_DEVICE_SESSION_UPDATE, NEW_DEVICE_SESSION_CANCEL, NEW_DEVICE_SESSION_USE)

@VisibleForTesting internal val NEW_VIEWER_PERMISSIONS_SET = setOf(ENV_CATALOG_GET) + NEW_VIEWER_SESSION_PERMISSIONS
@VisibleForTesting internal val NEW_ADMIN_PERMISSIONS_SET = NEW_VIEWER_PERMISSIONS_SET + NEW_ADMIN_ONLY_SESSION_PERMISSIONS
@VisibleForTesting internal val NEW_FULL_PERMISSIONS_SET = setOf(SERVICES_USE) + NEW_ADMIN_PERMISSIONS_SET

@VisibleForTesting internal val DDP_VIEWER_PERMISSIONS_SET = setOf(DEVICE_RUN_DEVICES_LIST) + NEW_VIEWER_SESSION_PERMISSIONS
@VisibleForTesting internal val DDP_ADMIN_PERMISSIONS_SET = DDP_VIEWER_PERMISSIONS_SET + NEW_ADMIN_ONLY_SESSION_PERMISSIONS
@VisibleForTesting internal val DDP_FULL_PERMISSIONS_SET = setOf(SERVICES_USE) + DDP_ADMIN_PERMISSIONS_SET

val VIEWER_PERMISSIONS_SET = setOf(ENV_CATALOG_GET, DEVICE_SESSION_GET, DEVICE_SESSION_LIST)

val ADMIN_PERMISSIONS_SET =
  VIEWER_PERMISSIONS_SET + setOf(DEVICE_SESSION_CREATE, DEVICE_SESSION_UPDATE, DEVICE_SESSION_CANCEL, DEVICE_SESSION_USE)

val FULL_PERMISSIONS_SET = setOf(SERVICES_USE) + ADMIN_PERMISSIONS_SET

private enum class PermissionSet(val viewer: Set<String>, val admin: Set<String>, val full: Set<String>) {
  LEGACY(VIEWER_PERMISSIONS_SET, ADMIN_PERMISSIONS_SET, FULL_PERMISSIONS_SET),
  DEVICE_STREAMING_FTL_CATALOG(NEW_VIEWER_PERMISSIONS_SET, NEW_ADMIN_PERMISSIONS_SET, NEW_FULL_PERMISSIONS_SET),
  DDP(DDP_VIEWER_PERMISSIONS_SET, DDP_ADMIN_PERMISSIONS_SET, DDP_FULL_PERMISSIONS_SET),
}

private fun permissionSetFor(isDefaultApiEnabled: Boolean): PermissionSet =
  when {
    !isDefaultApiEnabled -> PermissionSet.LEGACY
    StudioFlags.DIRECT_ACCESS_MIGRATE_TO_DDP.get() -> PermissionSet.DDP
    else -> PermissionSet.DEVICE_STREAMING_FTL_CATALOG
  }

internal fun fullPermissionsSet(isDefaultApiEnabled: Boolean): Set<String> = permissionSetFor(isDefaultApiEnabled).full

/**
 * Permission of the user for accessing Direct Access.
 *
 * @param missingPermissions Permissions missing from the active [fullPermissionsSet].
 */
sealed class DirectAccessPermissionStatus(val missingPermissions: Set<String>) {

  /** Unknown state of permissions */
  class Unknown(missingPermissions: Set<String>) : DirectAccessPermissionStatus(missingPermissions)

  /** User is missing SERVICE_USE which is required to use the service. */
  class MissingServiceUse(missingPermissions: Set<String>) : DirectAccessPermissionStatus(missingPermissions)

  /** User/Project does not have DA permissions */
  class None(missingPermissions: Set<String>) : DirectAccessPermissionStatus(missingPermissions)

  /** User has viewer permissions */
  class Viewer(missingPermissions: Set<String>) : DirectAccessPermissionStatus(missingPermissions)

  /** User has full DA admin permissions */
  class Full : DirectAccessPermissionStatus(emptySet())

  /** Device Streaming API is not enabled in the cloud project */
  object ApiNotEnabled : DirectAccessPermissionStatus(emptySet())

  /** Short error message string to display on device templates in Device Manager. */
  val templateErrorMessage: String?
    get() =
      when (this) {
        ApiNotEnabled -> "API is not enabled in project"
        is None -> "No permission in project"
        is Viewer,
        is MissingServiceUse,
        is Unknown -> "Insufficient permissions"
        is Full -> null
      }

  /** Detailed error message to display in activation exceptions or dialog tooltips for [cloudProject]. */
  fun getDetailedErrorMessage(cloudProject: String, includeMissingPermissionDetails: Boolean = false): String? =
    when (this) {
      ApiNotEnabled -> "Android Device Streaming API is not enabled in project $cloudProject. Enable it by visiting Google Cloud console."
      is None -> "You do not have access to Device Streaming in project $cloudProject."
      is Viewer,
      is MissingServiceUse,
      is Unknown -> {
        if (includeMissingPermissionDetails && missingPermissions.isNotEmpty()) {
          "You do not have full access to Device Streaming in project $cloudProject. You are missing the following permissions:<br>" +
            missingPermissions.joinToString("<br>")
        } else {
          "You do not have full access to Device Streaming in project $cloudProject. You are missing required permissions."
        }
      }
      is Full -> null
    }

  companion object {
    @VisibleForTesting
    internal fun parseFrom(permissions: Set<String>, isDefaultApiEnabled: Boolean = false): DirectAccessPermissionStatus =
      parseFrom(permissions, permissionSetFor(isDefaultApiEnabled))

    private fun parseFrom(permissions: Set<String>, required: PermissionSet): DirectAccessPermissionStatus {
      val missingPermissions = required.full - permissions
      // None of the permissions requested exist on the user's IAM role
      if (missingPermissions == required.full) return None(required.full)

      return if (missingPermissions.isEmpty()) {
        // All the required permissions exist for the user.
        Full()
      } else if (missingPermissions.contains(SERVICES_USE)) {
        MissingServiceUse(missingPermissions)
      } else if (missingPermissions.containsAll(required.admin)) {
        None(missingPermissions)
      } else if (permissions.containsAll(required.viewer)) {
        // User has viewer permissions
        Viewer(missingPermissions)
      } else {
        // Possibly a custom role with a mix of permissions from VIEWER and ADMIN.
        Unknown(missingPermissions)
      }
    }

    private fun getTestIamPermissionsResponse(
      cloudProject: CloudProjectEntry,
      applyUserProject: Boolean,
      fullPermissions: Set<String>,
    ): List<String> {
      return checkPermissions(fullPermissions, cloudProject, applyUserProject) ?: throw IOException("Got null response")
    }

    fun checkDirectAccessPermission(cloudProject: CloudProjectEntry, isDefaultApiEnabled: Boolean): DirectAccessPermissionStatus {
      val required = permissionSetFor(isDefaultApiEnabled)
      val permissions =
        try {
          getTestIamPermissionsResponse(cloudProject, true, required.full)
        } catch (e: IOException) {
          thisLogger().warn("Cloud Resource Manager API may not be enabled.", e)
          null
        }
          ?: try {
            getTestIamPermissionsResponse(cloudProject, false, required.full)
          } catch (e: IOException) {
            thisLogger().warn("Could not fetch permissions for user ${cloudProject.user} for project ${cloudProject.name}: ${e.message}")
            return None(required.full)
          }
      return parseFrom(permissions.toSet(), required)
    }
  }
}

internal fun checkPermissions(permissions: Set<String>, cloudProject: CloudProjectEntry, applyUserProject: Boolean = true): List<String>? {
  return service<CloudClientService>().client.testIamPermissions(cloudProject.name, permissions, applyUserProject)
}
