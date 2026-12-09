#!/bin/sh
# Plain FTP + explicit FTPS on 21, implicit FTPS on 990.
vsftpd /etc/vsftpd/vsftpd-implicit.conf &
exec vsftpd /etc/vsftpd/vsftpd-explicit.conf
