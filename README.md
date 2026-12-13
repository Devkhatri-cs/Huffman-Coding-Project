# Huffman Text Compressor

A Java console project that compresses UTF-8 text files with Huffman coding, restores them from a `.huf` archive, reports both compression ratio and space saved, verifies the round trip, and saves history, frequencies, and Huffman codes in MySQL.

## Project contents

- `HuffmanCompressorApp.java` - the complete program (33 Java classes, including the edge-case demo).
- `schema.sql` - creates the `huffman_db` database and its tables.
- `sample-input.txt` - a sample file for the demo.
- `lib` - put the MySQL Connector/J JAR here.

No Java framework is used. MySQL Connector/J is the JDBC driver needed for Java to connect to MySQL.

## Setup

1. Install JDK 21, MySQL Server, and MySQL Workbench.
2. Download the platform independent ZIP from [MySQL Connector/J](https://dev.mysql.com/downloads/connector/j/) and extract it.
3. Copy the `mysql-connector-j-*.jar` file from the extracted folder into this project's `lib` folder.
4. In MySQL Workbench, connect to your local server. Choose **File > Open SQL Script**, open `schema.sql`, and click the lightning bolt to run it.

## Compile and run (Windows Command Prompt)

Open CMD in this project folder. Set the database login in the same CMD window (replace the value with your MySQL root password; do not share it):

```cmd
set "DB_USER=root"
set "DB_PASSWORD=your_mysql_password"
```

Then compile and launch:

```cmd
javac -cp "lib\*" -d out HuffmanCompressorApp.java
java -cp "out;lib\*" huffman.HuffmanCompressorApp
```

If your MySQL password is blank, use `set "DB_PASSWORD="`. If you open a new CMD window, set these variables again.

## Compile and run (macOS / Linux)

Open a terminal in this project folder and set the database credentials:

```bash
export DB_USER=root
export DB_PASSWORD="your_mysql_password"
```

Then compile and launch (note the `:` classpath separator on macOS/Linux):

```bash
javac -cp "lib/*" -d out HuffmanCompressorApp.java
java -cp "out:lib/*" huffman.HuffmanCompressorApp
```

## Menu and demonstration

- **1 - Compress text file:** enter the input text file path and a destination `.huf` path. The program prints character frequencies, Huffman codes, original/compressed sizes, the original-to-compressed ratio, space saved, and whether restoring the saved archive reproduces the original text.
- **2 - Decompress `.huf` file:** enter the archive path and the path for the restored text file.
- **3 - View recent history:** show the most recent records saved in MySQL.
- **4 - Show built-in edge-case examples:** demonstrate empty text, one character, repeated characters, and ordinary text. These in-memory examples do not create files or MySQL history.
- **5 - Exit.**

For a quick demo, choose option 1 and use `sample-input.txt`. Save the archive as `sample-output.huf`. Then choose option 2 and restore it to `sample-restored.txt`.

## How the measurements work

- Compression ratio is `original file bytes / .huf file bytes`; e.g. `1.10:1` means the original is about 1.10 times the archive size.
- Space saved is `(1 - compressed bytes / original bytes) * 100`.
- The archive includes its header and character frequency table, so very small files may grow instead of shrink.
- Character coding uses Java UTF-16 `char` units. Byte sizes are measured from the UTF-8 files.

## Database tables

- `compression_history` stores file paths, byte sizes, and time.
- `character_frequency` stores each input character's frequency for a compression record.
- `huffman_code` stores each character's Huffman code for that record.

The `.huf` archive carries its own frequency table, so decompression does not need MySQL after the archive has been created.

## Environment variables

- `DB_URL` (optional): JDBC connection string. Defaults to `jdbc:mysql://localhost:3306/huffman_db?useSSL=false&serverTimezone=UTC`.
- `DB_USER` (optional): MySQL username. Defaults to `root`.
- `DB_PASSWORD` (optional): MySQL password. Defaults to an empty string.

## `.huf` archive format

Each `.huf` file written by `CompressionFileFormat` stores:

1. **Magic header (`4` bytes):** `0x48554631` (`HUF1`).
2. **Character count (`8` bytes `long`):** total UTF-16 `char` count of the original text.
3. **Frequency table size (`4` bytes `int`):** number of unique characters.
4. **Frequency entries:** each entry stores a `2`-byte `char` followed by an `8`-byte `long` frequency.
5. **Payload length (`4` bytes `int`) + bitstream bytes:** packed Huffman-encoded payload.
