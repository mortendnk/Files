#!/bin/sh
# Plain FTP + explicit FTPS on 21, implicit FTPS on 990.
# Standard descriptors stay as Docker sets them: vsftpd's standalone listener moves the client socket
# onto fds 0-2, and redirecting fd 0 to the log pipe made the listener crash (SIGSEGV) on the first
# connection. Exit codes are logged instead.
(vsftpd /etc/vsftpd/vsftpd-implicit.conf; echo "implicit vsftpd exited with $?") &
vsftpd /etc/vsftpd/vsftpd-explicit.conf
echo "explicit vsftpd exited with $?"
exit 1
