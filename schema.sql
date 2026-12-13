CREATE DATABASE IF NOT EXISTS huffman_db;
USE huffman_db;

CREATE TABLE IF NOT EXISTS compression_history (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    input_file VARCHAR(500) NOT NULL,
    output_file VARCHAR(500) NOT NULL,
    original_bytes BIGINT NOT NULL,
    compressed_bytes BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL
);

CREATE TABLE IF NOT EXISTS character_frequency (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    history_id BIGINT NOT NULL,
    character_value INT NOT NULL,
    frequency BIGINT NOT NULL,
    FOREIGN KEY (history_id) REFERENCES compression_history(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS huffman_code (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    history_id BIGINT NOT NULL,
    character_value INT NOT NULL,
    code_value TEXT NOT NULL,
    FOREIGN KEY (history_id) REFERENCES compression_history(id) ON DELETE CASCADE
);
