package com.careerdb.auth;

import java.util.Optional;

/** Verifies a Google Identity Services ID token (the "credential" returned by the Sign in with Google button). */
public interface GoogleIdTokenVerifier {

    record GoogleIdentity(String subject, String email) {
    }

    boolean isConfigured();

    String clientId();

    /** Returns the identity only when the token is valid, issued for our client id, and the email is verified. */
    Optional<GoogleIdentity> verify(String idToken);
}
