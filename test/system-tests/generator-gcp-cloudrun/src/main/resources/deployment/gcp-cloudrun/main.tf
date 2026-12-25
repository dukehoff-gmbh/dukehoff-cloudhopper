terraform {
  required_providers {
    google = {
      source  = "hashicorp/google"
      version = "~> 8.0"
    }
    random = {
      source  = "hashicorp/random"
      version = "~> 3.0"
    }
  }
}

provider "google" {
  project = var.gcp_project_id
  region  = var.gcp_region
}

variable "gcp_project_id" {
  description = "The GCP project ID"
  type        = string
  default     = "cloudhopper-tck"
}

variable "gcp_region" {
  description = "The GCP region to deploy to"
  type        = string
  default     = "us-central1"
}

variable "project_name" {
  description = "The name of the project"
  type        = string
  default     = "cloudhopper-tck"
}

variable "cloudscheduler_service_account_email" {
  description = "The service account Cloud Scheduler and Eventarc call the services as"
  type        = string
}

# The secret that the TCK function "secret" reads: referenced by name in cloudhopper_secrets,
# never part of cloudhopper_config. The binding applies it first, since the generated access
# grant refers to it by name.
variable "tck_secret" {
  description = "The value of the TCK secret"
  type        = string
  sensitive   = true
  default     = ""
}

resource "google_secret_manager_secret" "tck" {
  secret_id = "cloudhopper-tck-secret"
  replication {
    auto {}
  }
}

resource "google_secret_manager_secret_version" "tck" {
  secret      = google_secret_manager_secret.tck.id
  secret_data = var.tck_secret
}
