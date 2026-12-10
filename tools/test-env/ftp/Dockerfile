# Debian's vsftpd build: the Alpine (musl) build crashed with SIGSEGV on the first login in CI.
FROM debian:bookworm-slim
RUN apt-get update \
 && apt-get install -y --no-install-recommends vsftpd \
 && rm -rf /var/lib/apt/lists/* \
 && useradd -m -s /bin/bash testuser && echo "testuser:testpass" | chpasswd \
 && mkdir -p /home/testuser/data && chown testuser /home/testuser/data \
 && mkdir -p /var/run/vsftpd/empty
COPY vsftpd-explicit.conf vsftpd-implicit.conf start.sh /etc/vsftpd/
RUN chmod +x /etc/vsftpd/start.sh
EXPOSE 21 990 30000-30019
CMD ["/etc/vsftpd/start.sh"]
