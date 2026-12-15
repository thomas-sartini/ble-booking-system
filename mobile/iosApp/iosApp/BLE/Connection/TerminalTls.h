#ifndef TerminalTls_h
#define TerminalTls_h

#include <OpenSSL/ssl.h>
#include <OpenSSL/x509v3.h>

// Swift cannot import these OpenSSL macros directly.
static inline uint64_t terminal_tls_no_ticket_option(void) {
    return SSL_OP_NO_TICKET;
}

static inline uint64_t terminal_tls_no_renegotiation_option(void) {
    return SSL_OP_NO_RENEGOTIATION;
}

static inline void terminal_tls_set_session_cache_mode(SSL_CTX *context, long mode) {
    SSL_CTX_set_session_cache_mode(context, mode);
}

static inline void terminal_tls_set_max_cert_list(SSL_CTX *context, long size) {
    SSL_CTX_set_max_cert_list(context, size);
}

static inline long terminal_tls_set_min_proto_version(SSL_CTX *context, int version) {
    return SSL_CTX_set_min_proto_version(context, version);
}

static inline long terminal_tls_set_max_proto_version(SSL_CTX *context, int version) {
    return SSL_CTX_set_max_proto_version(context, version);
}

static inline long terminal_tls_set_groups(SSL_CTX *context, const char *groups) {
    return SSL_CTX_set1_groups_list(context, groups);
}

static inline long terminal_tls_set_signature_algorithms(SSL_CTX *context, const char *algorithms) {
    return SSL_CTX_set1_sigalgs_list(context, algorithms);
}

static inline long terminal_tls_get_extms_support(SSL *ssl) {
    return SSL_get_extms_support(ssl);
}

static inline int terminal_tls_peer_certificate_count(X509_STORE_CTX *store) {
    return sk_X509_num(X509_STORE_CTX_get0_untrusted(store));
}

#endif
