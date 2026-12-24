# Provider configuration and the variables the generated Terraform in target/deployment/gcp-cloudrun
# expects; rename to main.tf and adjust it, or copy the parts into your own root module. The
# generated files declare their own variables; do not repeat them here.

terraform {
  # Keep the state in a Cloud Storage bucket instead of the local directory (optional):
  # backend "gcs" {
  #   bucket = "my-terraform-state"
  #   prefix = "cloudhopper"
  # }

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
}

variable "gcp_region" {
  description = "The region of the services, e.g. europe-west1"
  type        = string
}

variable "project_name" {
  description = "The name of the project, part of the names of services and service accounts"
  type        = string
}

variable "cloudscheduler_service_account_email" {
  description = "The service account Cloud Scheduler and Eventarc call the services as"
  type        = string
}
