package io.oz.albumtier;

/**
 * Seals secrets, e.g. users' passwords, saved in a client's settings.
 *
 * <p>Implemented by each platform with a key the settings never hold, e.g. a non-exportable
 * key in the Android Keystore, so that reading the settings doesn't reveal the secrets.</p>
 *
 * @since 0.7.6
 */
public interface ISecret {
	/**
	 * @param plain
	 * @return the sealed text, to be saved; null if plain is null
	 */
	String seal(String plain);

	/**
	 * @param sealed by {@link #seal(String)}
	 * @return the plain text, or null if it can't be opened, e.g. the key is lost
	 * after restoring the app on another device; then the user enters the secret again.
	 */
	String open(String sealed);
}
