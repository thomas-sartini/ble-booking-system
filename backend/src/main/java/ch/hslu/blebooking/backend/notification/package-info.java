/**
 * Email delivery. {@link ch.hslu.blebooking.backend.notification.MailService} sends over SMTP or Brevo for every
 * module. The module also sends the booking emails (docs/api/booking-api.md §6): it listens to the booking events
 * after commit and loads what it needs through the public APIs of the other modules.
 */
@ApplicationModule(allowedDependencies = { "booking", "user", "resource", "audit", "common" })
package ch.hslu.blebooking.backend.notification;

import org.springframework.modulith.ApplicationModule;
