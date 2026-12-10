FROM lscr.io/linuxserver/openssh-server:latest
# Init scripts must be owned by root, which a bind mount from the host is not.
COPY --chown=root:root --chmod=755 50-test-sshd.sh /custom-cont-init.d/50-test-sshd.sh
