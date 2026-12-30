-- User data that releases from v2.12.2 can also hold.
UPDATE media_source
SET aurral_companion = '{"enabled":true,"baseUrl":"https://aurral.example.test","username":"alice","password":"aurral-password","customHeaders":[{"name":"X-Aurral","value":"a"}]}'
WHERE id = 'a';
