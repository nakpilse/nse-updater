package io.github.nakpilse.selfupdater.validate;

/**
 * A check run against the staged update before anything in production is touched.
 * Throw {@link io.github.nakpilse.selfupdater.UpdateException} (or any exception) to reject the update.
 *
 * <p>Declare your own validators as Spring beans; they run after the built-in ones, in {@code @Order}.
 */
@FunctionalInterface
public interface UpdateValidator {

    void validate(ValidationContext context) throws Exception;

    default String name() {
        return getClass().getSimpleName();
    }
}
