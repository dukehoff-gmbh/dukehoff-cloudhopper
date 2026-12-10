resource "google_cloud_scheduler_job" "${handlerInfo.functionId}_schedule" {
  name     = "${"$"}{var.cloudhopper_name_prefix}${handlerInfo.functionId}-schedule"
  schedule = "${scheduleExpression}"
  time_zone = "${scheduleTimezone}"

  http_target {
    http_method = "POST"
    uri         = "https://${"$"}{var.gcp_region}-${"$"}{var.gcp_project_id}.cloudfunctions.net/${"$"}{var.cloudhopper_name_prefix}${handlerInfo.functionId}"

    oidc_token {
      service_account_email = var.cloudscheduler_service_account_email
      audience              = "https://${"$"}{var.gcp_region}-${"$"}{var.gcp_project_id}.cloudfunctions.net/${"$"}{var.cloudhopper_name_prefix}${handlerInfo.functionId}"
    }
  }
}

output "${handlerInfo.functionId}_schedule_time_zone" {
  value = google_cloud_scheduler_job.${handlerInfo.functionId}_schedule.time_zone
}
