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
