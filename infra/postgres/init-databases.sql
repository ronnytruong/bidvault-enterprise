-- Create isolated service roles and logical databases for BidVault (Database-per-Service)

CREATE ROLE identity_user WITH LOGIN PASSWORD 'identity_dev_pass';
CREATE ROLE wallet_user WITH LOGIN PASSWORD 'wallet_dev_pass';
CREATE ROLE auction_user WITH LOGIN PASSWORD 'auction_dev_pass';
CREATE ROLE ai_fraud_user WITH LOGIN PASSWORD 'ai_fraud_dev_pass';

-- Dedicated replication role for Debezium CDC (Phase 4)
CREATE ROLE debezium_user WITH LOGIN REPLICATION PASSWORD 'debezium_dev_pass';
GRANT pg_read_all_data TO debezium_user;

CREATE DATABASE identity_db OWNER identity_user;
CREATE DATABASE wallet_db OWNER wallet_user;
CREATE DATABASE auction_db OWNER auction_user;
CREATE DATABASE ai_fraud_db OWNER ai_fraud_user;

-- Allow Debezium to create publications on CDC-enabled databases
GRANT CREATE ON DATABASE wallet_db TO debezium_user;
GRANT CREATE ON DATABASE auction_db TO debezium_user;
