CREATE TABLE actor (
    actor_id INTEGER PRIMARY KEY,
    first_name TEXT NOT NULL,
    last_name TEXT NOT NULL,
    last_update TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX actor_last_name ON actor(last_name);
INSERT INTO actor (actor_id, first_name, last_name) VALUES
(1,'NINA','BAKER'), (2,'ROSA','JOHNSON'), (3,'HUGO','JONES'), (4,'LI','CHEN'),
(5,'AMIR','JORDAN'), (6,'SARA','JOHNSON'), (7,'ALMA','JONES'), (8,'RITA','ROWE');
