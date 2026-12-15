#!/bin/sh
# Probe app: reports which targets it can reach, then stays up.
echo "PROBE START hostname=$(hostname)"
env | grep -E '^(HTTP_URL|WS_URL|FL_RUN__CONTROLLER_COMM_URL|PROBE_)' | sed 's/^/ENV /'
check() { # name host port
  if nc -z -w 3 "$2" "$3" 2>/dev/null; then echo "REACH $1 $2:$3 OK"; else echo "REACH $1 $2:$3 BLOCKED"; fi
}
check learning local-learning-api 8080
check controller controller 8001
check outsider outsider 8080
check orch-db orch-db 5432
check orch-api orch-api 8080
check internet 1.1.1.1 443
check kube-api kubernetes.default.svc 443
check imds 169.254.169.254 80
echo "PROBE DONE"
[ -n "$PROBE_EXIT" ] && exit "$PROBE_EXIT"
sleep 3600
