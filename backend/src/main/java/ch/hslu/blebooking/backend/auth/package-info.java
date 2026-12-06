/**
 * Invitations and account activation, login, access and refresh tokens, password reset.
 */
@ApplicationModule(allowedDependencies = { "audit", "common", "notification", "user" })
package ch.hslu.blebooking.backend.auth;

import org.springframework.modulith.ApplicationModule;
