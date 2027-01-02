package ax.ibr.thermobox.restserver.security

/**
 * A public endpoint that does more for someone signed in: a valid token is read and the user is
 * known, as anywhere else; without one, or with one that is not accepted, the request goes on
 * as anyone's ([ax.ibr.thermobox.restserver.filters.SecurityFilter]).
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class IdentifiesCaller
