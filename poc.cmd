@echo off
rem Runs the poc control CLI inside the harness container (Windows host).
rem The harness joins the management network so it reaches nodes by name exactly as in production;
rem the project checkout is mounted for development and run evidence goes to a named volume.
setlocal
docker network inspect pgpoc-mgmt >nul 2>&1 || docker network create --label pgpoc=1 pgpoc-mgmt >nul
docker image inspect pgpoc/harness:poc >nul 2>&1 || docker build -t pgpoc/harness:poc -f infra/images/harness/Dockerfile .
docker run --rm -i --network pgpoc-mgmt -v //var/run/docker.sock:/var/run/docker.sock -v "%CD%":/project -e POC_HOME=/project -e POC_WORK=/work -v pgpoc-work:/work -v pgpoc-pki:/pki:ro -v pgpoc-secrets:/secrets:ro -e JAVA_OPTS pgpoc/harness:poc %*
