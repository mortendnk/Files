FROM httpd:2.4-alpine
RUN apk add --no-cache apache2-utils \
 && mkdir -p /usr/local/apache2/dav/basic /usr/local/apache2/dav/digest /usr/local/apache2/var \
 && chown -R www-data:www-data /usr/local/apache2/dav /usr/local/apache2/var \
 && htpasswd -bc /usr/local/apache2/conf/htpasswd testuser testpass \
 && (printf 'testuser:dav:'; printf 'testuser:dav:testpass' | md5sum | cut -d' ' -f1) > /usr/local/apache2/conf/htdigest
COPY dav.conf /usr/local/apache2/conf/extra/dav.conf
RUN echo "Include conf/extra/dav.conf" >> /usr/local/apache2/conf/httpd.conf
