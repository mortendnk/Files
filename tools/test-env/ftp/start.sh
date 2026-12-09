#!/bin/sh
# Plain FTP + explicit FTPS on 21, implicit FTPS on 990.
# vsftpd reports fatal startup errors ("500 OOPS: ...") on fd 0, which is /dev/null in a container;
# point fd 0 at stdout so that such errors show up in `docker compose logs`.
set -e
vsftpd /etc/vsftpd/vsftpd-implicit.conf 0>&1 &
exec vsftpd /etc/vsftpd/vsftpd-explicit.conf 0>&1
