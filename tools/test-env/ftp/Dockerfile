FROM alpine:3.21
RUN apk add --no-cache vsftpd \
 && adduser -D testuser && echo "testuser:testpass" | chpasswd \
 && mkdir -p /home/testuser/data && chown testuser /home/testuser/data \
 && mkdir -p /var/run/vsftpd/empty
COPY vsftpd-explicit.conf vsftpd-implicit.conf start.sh /etc/vsftpd/
RUN chmod +x /etc/vsftpd/start.sh
EXPOSE 21 990 30000-30019
CMD ["/etc/vsftpd/start.sh"]
