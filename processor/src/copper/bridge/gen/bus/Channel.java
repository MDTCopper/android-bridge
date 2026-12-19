package copper.bridge.gen.bus;

/** The three things a bus row can be. */
enum Channel {
    /** Queued to the target side's pumping thread. */
    POST("Post"),
    /** Carries an outcome back to the side that issued a post. */
    ANSWER("Answer"),
    /** Not queued at all: performed on the calling thread. */
    DIRECT("Direct");

    final String cpp;

    Channel(String cpp) {
        this.cpp = cpp;
    }

    boolean pumped() {
        return this != DIRECT;
    }
}
