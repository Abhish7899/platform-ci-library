def runWithOptionalGitHub(String credId, Closure body) {
    if (credId) {
        withCredentials([string(credentialsId: credId, variable: 'GITHUB_TOKEN')]) {
            body()
        }
    } else {
        body()
    }
}

def call(Map config = [:]) {
    def envName         = config.env ?: error("Missing 'env' parameter")
    def layer           = config.layer ?: error("Missing 'layer' parameter")
    def requireApproval = config.containsKey('requireApproval') ? config.requireApproval : (envName == 'prod')
    def githubCredId    = config.githubCredId ?: ''

    pipeline {
        agent none

        options {
            disableConcurrentBuilds()
            timestamps()
            timeout(time: 30, unit: 'MINUTES')
        }

        stages {
            stage('Init, Validate & Plan') {
                agent any
                steps {
                    dir("live/${envName}/${layer}") {
                        script {
                            runWithOptionalGitHub(githubCredId) {
                                sh '''
                                    set -euo pipefail
                                    terraform fmt -check -recursive
                                    terraform init -input=false
                                    terraform validate
                                    terraform plan -input=false -out=tfplan
                                '''
                            }
                        }
                        stash name: "tfplan-${envName}-${layer}", includes: 'tfplan'
                    }
                }
            }

            stage('Approval') {
                when {
                    branch 'main'
                    expression { return requireApproval }
                }
                steps {
                    timeout(time: 15, unit: 'MINUTES') {
                        input message: "Apply Terraform plan to ${envName}/${layer}?", ok: 'Apply'
                    }
                }
            }

            stage('Apply') {
                when {
                    branch 'main'
                }
                agent any
                steps {
                    dir("live/${envName}/${layer}") {
                        unstash "tfplan-${envName}-${layer}"
                        script {
                            runWithOptionalGitHub(githubCredId) {
                                sh '''
                                    set -euo pipefail
                                    terraform init -input=false
                                    terraform apply -input=false tfplan
                                '''
                            }
                        }
                    }
                }
            }
        }
    }
}
