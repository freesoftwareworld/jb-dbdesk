package dev.dbdesk;

/**
 * A console's transaction as of its last statement. {@code failed}: PostgreSQL ignores everything but a rollback.
 * {@code changes}: it wrote something, which a rollback would undo.
 */
record Transaction(boolean open,boolean failed,boolean changes) {
    static final Transaction NONE=new Transaction(false,false,false);

    /** What a transaction sees of the others. {@code sql} sets it for the session. */
    enum Isolation {
        DEFAULT("Database Default","RESET default_transaction_isolation"),
        READ_UNCOMMITTED("Read Uncommitted","SET default_transaction_isolation TO 'read uncommitted'"),
        READ_COMMITTED("Read Committed","SET default_transaction_isolation TO 'read committed'"),
        REPEATABLE_READ("Repeatable Read","SET default_transaction_isolation TO 'repeatable read'"),
        SERIALIZABLE("Serializable","SET default_transaction_isolation TO 'serializable'");
        final String label,sql;
        Isolation(String label,String sql){this.label=label;this.sql=sql;}
    }

    /** How a console works with transactions: whether the user ends them, and their isolation. */
    record Mode(boolean manual,Isolation isolation) {
        // A session saved by another version, or edited by hand, may miss the level.
        Mode{isolation=isolation==null?Isolation.DEFAULT:isolation;}
        static final Mode AUTO=new Mode(false,Isolation.DEFAULT),MANUAL=new Mode(true,Isolation.DEFAULT);
        Mode manual(boolean next){return new Mode(next,isolation);}
        Mode isolation(Isolation next){return new Mode(manual,next);}
        /** Whether a transaction has to end before this mode becomes {@code next}. */
        boolean ends(Mode next){return manual && !next.manual || isolation!=next.isolation;}
        @Override public String toString(){return manual?"Manual":"Auto";}
    }
}
