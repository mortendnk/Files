FROM alpine:3.21
RUN apk add --no-cache samba-server samba-common-tools \
 && adduser -D -H testuser \
 && (echo testpass; echo testpass) | smbpasswd -s -a testuser \
 && mkdir -p /srv/private /srv/public "/srv/Ümläut Freigabe" /srv/homes/testuser \
 && chown -R testuser /srv
COPY smb.conf /etc/samba/smb.conf
EXPOSE 445
CMD ["smbd", "--foreground", "--no-process-group", "--debug-stdout"]
