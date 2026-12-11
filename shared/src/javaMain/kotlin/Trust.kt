package com.cinexdr

/**
 * Certificate authorities trusted together: [system]'s own and those of a PEM list (Mozilla's, assets/cacert.pem),
 * read one by one, as the list has words between its certificates. Certificates are checked just as fully against them.
 */
fun trustWith(system: List<java.security.cert.X509Certificate>, pem: String): Pair<javax.net.ssl.SSLSocketFactory, javax.net.ssl.X509TrustManager> {
    val keys = java.security.KeyStore.getInstance(java.security.KeyStore.getDefaultType()).apply { load(null) }
    system.forEachIndexed { i, c -> keys.setCertificateEntry("system$i", c) }
    val made = java.security.cert.CertificateFactory.getInstance("X.509")
    Regex("-----BEGIN CERTIFICATE-----[^-]+-----END CERTIFICATE-----").findAll(pem).forEachIndexed { i, m ->
        runCatching { keys.setCertificateEntry("list$i", made.generateCertificate(m.value.byteInputStream())) }
    }
    val trust = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm()).apply { init(keys) }
        .trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().first()
    val tls = javax.net.ssl.SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
    return tls.socketFactory to trust
}
