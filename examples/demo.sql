BEGIN;
CREATE TABLE customers (
    id INTEGER PRIMARY KEY,
    name TEXT NOT NULL,
    email TEXT NOT NULL UNIQUE,
    city TEXT NOT NULL
);
CREATE INDEX customers_city_name ON customers(city, name);
WITH RECURSIVE seq(id) AS (
    SELECT 1 UNION ALL SELECT id+1 FROM seq WHERE id<240
)
INSERT INTO customers
SELECT id, printf('Customer %03d',id), printf('customer%d@example.com',id),
       CASE id%3 WHEN 0 THEN 'Казань' WHEN 1 THEN 'Москва' ELSE 'Самара' END FROM seq;
CREATE TABLE orders (
    id INTEGER PRIMARY KEY,
    customer_id INTEGER NOT NULL REFERENCES customers(id),
    amount INTEGER NOT NULL CHECK(amount>0),
    status TEXT NOT NULL DEFAULT 'new'
);
CREATE INDEX orders_customer_status ON orders(customer_id, status);
CREATE INDEX orders_pending ON orders(amount DESC) WHERE status='new';
INSERT INTO orders SELECT id,id,100+(id*47)%900,
    CASE WHEN id%4=0 THEN 'new' ELSE 'paid' END FROM customers;
CREATE VIEW revenue_by_city AS
    SELECT city, sum(amount) AS revenue FROM customers JOIN orders ON customers.id=orders.customer_id
    WHERE status='paid' GROUP BY city;
COMMIT;
