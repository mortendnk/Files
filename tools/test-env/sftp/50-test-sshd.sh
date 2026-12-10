#!/bin/sh
# Runs inside the linuxserver/openssh-server container before sshd starts.
# OpenSSH >= 9.8 penalises source addresses whose connections fail before authentication
# (PerSourcePenalties). The contract tests deliberately reject host keys and passwords from
# 127.0.0.1, which would lock out every following test. Never do this on a real server.
CONF=/config/sshd/sshd_config
grep -q '^PerSourcePenalties' "$CONF" || echo 'PerSourcePenalties no' >> "$CONF"
grep -q '^MaxStartups' "$CONF" || echo 'MaxStartups 100' >> "$CONF"
