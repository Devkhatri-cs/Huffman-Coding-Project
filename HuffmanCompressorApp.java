package huffman;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

public class HuffmanCompressorApp {
    public static void main(String[] args) {
        try (InputReader input = new InputReader(new Scanner(System.in))) {
            AppConfig config = AppConfig.fromEnvironment();
            DatabaseInitializer.initialize(config);
            ConsoleMenu menu = new ConsoleMenu(input, new CompressionController(input, config));
            menu.run();
        } catch (DatabaseException e) {
            System.err.println("Database error: " + e.getMessage());
            System.err.println("Check MySQL is running and configure DB_URL, DB_USER, DB_PASSWORD.");
        } catch (Exception e) {
            System.err.println("Application error: " + e.getMessage());
        }
    }
}

class AppConfig {
    final String url, user, password;
    private AppConfig(String url, String user, String password) { this.url=url; this.user=user; this.password=password; }
    static AppConfig fromEnvironment() {
        return new AppConfig(value("DB_URL", "jdbc:mysql://localhost:3306/huffman_db?useSSL=false&serverTimezone=UTC"),
                value("DB_USER", "root"), value("DB_PASSWORD", ""));
    }
    private static String value(String key, String fallback) { String v=System.getenv(key); return v==null ? fallback : v; }
}

class InputReader implements AutoCloseable {
    private final Scanner scanner;
    InputReader(Scanner scanner) { this.scanner=scanner; }
    String readLine(String prompt) { System.out.print(prompt); return scanner.nextLine().trim(); }
    int readInt(String prompt) {
        while (true) try { return Integer.parseInt(readLine(prompt)); }
        catch (NumberFormatException e) { System.out.println("Enter a whole number."); }
    }
    @Override public void close() { scanner.close(); }
}

class ConsoleMenu {
    private final InputReader input; private final CompressionController controller;
    ConsoleMenu(InputReader input, CompressionController controller) { this.input=input; this.controller=controller; }
    void run() {
        boolean running=true;
        while (running) {
            System.out.println("\n=== HUFFMAN TEXT COMPRESSOR ===\n1. Compress text file\n2. Decompress .huf file\n3. View recent history\n4. Show built-in edge-case examples\n5. Exit");
            switch (input.readInt("Choice: ")) {
                case 1 -> controller.compress(); case 2 -> controller.decompress(); case 3 -> controller.history();
                case 4 -> controller.edgeCases(); case 5 -> running=false; default -> System.out.println("Choose 1-5.");
            }
        }
    }
}

class CompressionController {
    private final InputReader input; private final CompressionService compression;
    private final DecompressionService decompression; private final ReportService reports;
    CompressionController(InputReader input, AppConfig c) {
        this.input=input; HistoryRepository h=new HistoryRepository(c); FrequencyRepository f=new FrequencyRepository(c);
        CodeRepository codes=new CodeRepository(c); this.compression=new CompressionService(new FileService(), new HuffmanCodec(), new CompressionRepository(c), f, codes);
        this.decompression=new DecompressionService(new FileService(), new HuffmanCodec()); this.reports=new ReportService(h);
    }
    void compress() {
        try {
            Path in=Path.of(input.readLine("Input text file path: "));
            Path out=Path.of(input.readLine("Output .huf path: "));
            CompressionResult r=compression.compress(in,out);
            System.out.printf("Original size: %d bytes | Compressed size: %d bytes%n",r.originalBytes,r.compressedBytes);
            String ratio = r.originalBytes == 0 ? "N/A" : String.format(Locale.ROOT,"%.2f:1",r.metrics.compressionRatio());
            System.out.printf("Compression ratio (original/compressed): %s | Space saved: %.2f%%%n",ratio,r.metrics.savedPercent());
            System.out.println("\nCharacter | Frequency | Huffman code");
            System.out.println("-----------+-----------+-------------");
            r.frequencies.forEach((character, frequency) ->
                    System.out.printf("%-10s | %-9d | %s%n", printable(character), frequency, r.codes.get(character)));
            System.out.println("Round-trip verification: " + (r.roundTripVerified ? "PASS (restored text matches input)" : "FAIL"));
        } catch (Exception e) { System.out.println("Compression failed: "+e.getMessage()); }
    }
    void decompress() {
        try { Path in=Path.of(input.readLine("Input .huf path: ")); Path out=Path.of(input.readLine("Output text path: "));
            DecompressionResult r=decompression.decompress(in,out); System.out.println("Restored "+r.restoredBytes+" bytes to "+r.output);
        } catch (Exception e) { System.out.println("Decompression failed: "+e.getMessage()); }
    }
    void history() { try { reports.printRecent(); } catch (DatabaseException e) { System.out.println(e.getMessage()); } }
    void edgeCases() { new EdgeCaseDemo().run(); }
    private String printable(char c) { return Character.isISOControl(c) ? String.format("U+%04X",(int)c) : "'"+c+"'"; }
}

class DatabaseException extends RuntimeException { DatabaseException(String m, Throwable c) { super(m,c); } }
class ValidationException extends RuntimeException { ValidationException(String m) { super(m); } }

class DbConnectionFactory {
    private final AppConfig config; DbConnectionFactory(AppConfig config) { this.config=config; }
    Connection open() throws SQLException { return DriverManager.getConnection(config.url,config.user,config.password); }
}

class DatabaseInitializer {
    static void initialize(AppConfig c) {
        DbConnectionFactory factory=new DbConnectionFactory(c);
        try (Connection con=factory.open(); Statement st=con.createStatement()) {
            st.executeUpdate("CREATE TABLE IF NOT EXISTS compression_history (id BIGINT PRIMARY KEY AUTO_INCREMENT, input_file VARCHAR(500) NOT NULL, output_file VARCHAR(500) NOT NULL, original_bytes BIGINT NOT NULL, compressed_bytes BIGINT NOT NULL, created_at TIMESTAMP NOT NULL)");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS character_frequency (id BIGINT PRIMARY KEY AUTO_INCREMENT, history_id BIGINT NOT NULL, character_value INT NOT NULL, frequency BIGINT NOT NULL, FOREIGN KEY(history_id) REFERENCES compression_history(id) ON DELETE CASCADE)");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS huffman_code (id BIGINT PRIMARY KEY AUTO_INCREMENT, history_id BIGINT NOT NULL, character_value INT NOT NULL, code_value TEXT NOT NULL, FOREIGN KEY(history_id) REFERENCES compression_history(id) ON DELETE CASCADE)");
        } catch (SQLException e) { throw new DatabaseException("Could not initialize schema. Create database huffman_db first. "+e.getMessage(),e); }
    }
}

class FileService {
    String readText(Path p) throws IOException { if (!Files.isRegularFile(p)) throw new ValidationException("Input file does not exist."); return Files.readString(p,StandardCharsets.UTF_8); }
    void writeText(Path p,String text) throws IOException { createParent(p); Files.writeString(p,text,StandardCharsets.UTF_8); }
    void writeBytes(Path p,byte[] data) throws IOException { createParent(p); Files.write(p,data); }
    byte[] readBytes(Path p) throws IOException { return Files.readAllBytes(p); }
    private void createParent(Path p) throws IOException { Path parent=p.toAbsolutePath().getParent(); if(parent!=null) Files.createDirectories(parent); }
}

class HuffmanNode implements Comparable<HuffmanNode> {
    final char character; final long frequency; final HuffmanNode left,right;
    HuffmanNode(char c,long f,HuffmanNode l,HuffmanNode r) { character=c; frequency=f; left=l; right=r; }
    boolean isLeaf() { return left==null && right==null; }
    public int compareTo(HuffmanNode n) { int f=Long.compare(frequency,n.frequency); return f!=0?f:Character.compare(character,n.character); }
}

class HuffmanTreeBuilder {
    /** Builds a Huffman tree from character frequencies, or returns null when empty. */
    HuffmanNode build(Map<Character, Long> frequencies) {
        if (frequencies == null || frequencies.isEmpty()) {
            return null;
        }
        PriorityQueue<HuffmanNode> queue = new PriorityQueue<>();
        for (Map.Entry<Character, Long> entry : frequencies.entrySet()) {
            Long freq = entry.getValue();
            if (freq == null || freq <= 0) {
                throw new ValidationException("Character frequency must be positive.");
            }
            queue.add(new HuffmanNode(entry.getKey(), freq, null, null));
        }
        while (queue.size() > 1) {
            HuffmanNode left = queue.remove();
            HuffmanNode right = queue.remove();
            queue.add(new HuffmanNode('\0', left.frequency + right.frequency, left, right));
        }
        return queue.remove();
    }
}

class CodeTableBuilder {
    /** Generates prefix-free binary codes from a Huffman tree (left=0, right=1). */
    Map<Character, String> build(HuffmanNode root) {
        Map<Character, String> result = new TreeMap<>();
        if (root != null) {
            walk(root, "", result);
        }
        return result;
    }

    private void walk(HuffmanNode node, String prefix, Map<Character, String> out) {
        if (node.isLeaf()) {
            // Single-character input has no branches, so assign "0" as its code.
            out.put(node.character, prefix.isEmpty() ? "0" : prefix);
            return;
        }
        walk(node.left, prefix + "0", out);
        walk(node.right, prefix + "1", out);
    }
}

class BitWriter {
    private final ByteArrayOutputStream bytes=new ByteArrayOutputStream(); private int current,used;
    void write(String bits) { for(char b:bits.toCharArray()) { current=(current<<1)|(b=='1'?1:0); if(++used==8) flushByte(); } }
    byte[] finish() { if(used>0) { current <<= (8-used); flushByte(); } return bytes.toByteArray(); }
    private void flushByte() { bytes.write(current); current=0; used=0; }
}

class BitReader {
    private final byte[] bytes; private int position;
    BitReader(byte[] bytes) { this.bytes=bytes; }
    int readBit() { if(position>=bytes.length*8) return -1; int bit=(bytes[position/8]>>(7-position%8))&1; position++; return bit; }
}

class HuffmanCodec {
    private final HuffmanTreeBuilder trees = new HuffmanTreeBuilder();
    private final CodeTableBuilder tables = new CodeTableBuilder();

    /** Encodes text into a frequency table, Huffman code map, and packed bitstream. */
    EncodedText encode(String text) {
        if (text == null) {
            throw new ValidationException("Input text cannot be null.");
        }
        Map<Character, Long> freq = countFrequencies(text);
        HuffmanNode root = trees.build(freq);
        Map<Character, String> codes = tables.build(root);
        BitWriter writer = new BitWriter();
        for (int i = 0; i < text.length(); i++) {
            writer.write(codes.get(text.charAt(i)));
        }
        return new EncodedText(freq, codes, writer.finish(), text.length());
    }

    /** Rebuilds the Huffman tree from frequencies and decodes exactly charCount characters. */
    String decode(Map<Character, Long> frequencies, byte[] payload, long charCount) {
        if (charCount < 0) {
            throw new ValidationException("Invalid character count.");
        }
        if (charCount == 0) {
            return "";
        }
        if (frequencies == null || payload == null) {
            throw new ValidationException("Compressed data is incomplete.");
        }
        HuffmanNode root = trees.build(frequencies);
        if (root == null) {
            throw new ValidationException("Compressed file has no character table.");
        }
        if (root.isLeaf()) {
            return String.valueOf(root.character).repeat(Math.toIntExact(charCount));
        }
        StringBuilder out = new StringBuilder();
        BitReader bits = new BitReader(payload);
        HuffmanNode node = root;
        while (out.length() < charCount) {
            int bit = bits.readBit();
            if (bit < 0) {
                throw new ValidationException("Compressed data ended unexpectedly.");
            }
            node = (bit == 0) ? node.left : node.right;
            if (node.isLeaf()) {
                out.append(node.character);
                node = root;
            }
        }
        return out.toString();
    }

    private Map<Character, Long> countFrequencies(String text) {
        Map<Character, Long> freq = new TreeMap<>();
        for (int i = 0; i < text.length(); i++) {
            freq.merge(text.charAt(i), 1L, Long::sum);
        }
        return freq;
    }
}

class EncodedText {
    final Map<Character,Long> frequencies; final Map<Character,String> codes; final byte[] payload; final long charCount;
    EncodedText(Map<Character,Long> f,Map<Character,String> c,byte[] p,long n) { frequencies=f; codes=c; payload=p; charCount=n; }
}

class CompressionMetrics {
    final long originalBytes,compressedBytes;
    CompressionMetrics(long o,long c) { originalBytes=o; compressedBytes=c; }
    double savedPercent() { return originalBytes==0?0.0:(1.0-(double)compressedBytes/originalBytes)*100.0; }
    double compressionRatio() { return compressedBytes==0?0.0:(double)originalBytes/compressedBytes; }
}

class CompressionResult {
    long id,originalBytes,compressedBytes; final Map<Character,String> codes; final Map<Character,Long> frequencies; final CompressionMetrics metrics; final boolean roundTripVerified;
    CompressionResult(long id,long o,long c,Map<Character,String> codes,Map<Character,Long> frequencies,boolean verified) { this.id=id; originalBytes=o; compressedBytes=c; this.codes=codes; this.frequencies=frequencies; this.roundTripVerified=verified; metrics=new CompressionMetrics(o,c); }
}
class DecompressionResult { final Path output; final long restoredBytes; DecompressionResult(Path p,long b) { output=p; restoredBytes=b; } }
class CompressionHistory { long id,originalBytes,compressedBytes; String input,output; LocalDateTime createdAt; }
class FrequencyRecord { final char character; final long frequency; FrequencyRecord(char c,long f) { character=c; frequency=f; } }
class CodeRecord { final char character; final String code; CodeRecord(char c,String s) { character=c; code=s; } }

class CompressionFileFormat {
    private static final int MAGIC=0x48554631;
    byte[] pack(EncodedText encoded) throws IOException {
        ByteArrayOutputStream buffer=new ByteArrayOutputStream(); DataOutputStream out=new DataOutputStream(buffer);
        out.writeInt(MAGIC); out.writeLong(encoded.charCount); out.writeInt(encoded.frequencies.size());
        for(var e:encoded.frequencies.entrySet()) { out.writeChar(e.getKey()); out.writeLong(e.getValue()); }
        out.writeInt(encoded.payload.length); out.write(encoded.payload); out.flush(); return buffer.toByteArray();
    }
    FileContents unpack(byte[] data) throws IOException {
        DataInputStream in=new DataInputStream(new ByteArrayInputStream(data));
        if(in.readInt()!=MAGIC) throw new ValidationException("This is not a supported .huf file.");
        long count=in.readLong(); int size=in.readInt(); if(count<0||size<0||size>65536) throw new ValidationException("Invalid compressed file header.");
        Map<Character,Long> freq=new TreeMap<>(); for(int i=0;i<size;i++) freq.put(in.readChar(),in.readLong());
        int n=in.readInt(); if(n<0||n>data.length) throw new ValidationException("Invalid compressed payload length.");
        return new FileContents(count,freq,in.readNBytes(n));
    }
}
class FileContents { final long count; final Map<Character,Long> frequencies; final byte[] payload; FileContents(long c,Map<Character,Long> f,byte[] p){count=c;frequencies=f;payload=p;} }

class CompressionRepository {
    private final DbConnectionFactory db; CompressionRepository(AppConfig c){db=new DbConnectionFactory(c);}
    long save(String in,String out,long original,long compressed) {
        String sql="INSERT INTO compression_history(input_file,output_file,original_bytes,compressed_bytes,created_at) VALUES(?,?,?,?,?)";
        try(Connection c=db.open();PreparedStatement p=c.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS)) {
            p.setString(1,in);p.setString(2,out);p.setLong(3,original);p.setLong(4,compressed);p.setTimestamp(5,Timestamp.valueOf(LocalDateTime.now()));p.executeUpdate();
            try(ResultSet r=p.getGeneratedKeys()){if(r.next())return r.getLong(1);throw new SQLException("Missing generated history ID");}
        }catch(SQLException e){throw new DatabaseException("Could not save compression history: "+e.getMessage(),e);}
    }
}
class FrequencyRepository {
    private final DbConnectionFactory db; FrequencyRepository(AppConfig c){db=new DbConnectionFactory(c);}
    void save(long id,Map<Character,Long> map){String sql="INSERT INTO character_frequency(history_id,character_value,frequency) VALUES(?,?,?)";
        try(Connection c=db.open();PreparedStatement p=c.prepareStatement(sql)){for(var e:map.entrySet()){p.setLong(1,id);p.setInt(2,e.getKey());p.setLong(3,e.getValue());p.addBatch();}p.executeBatch();}
        catch(SQLException e){throw new DatabaseException("Could not save character frequencies: "+e.getMessage(),e);}}
}
class CodeRepository {
    private final DbConnectionFactory db; CodeRepository(AppConfig c){db=new DbConnectionFactory(c);}
    void save(long id,Map<Character,String> map){String sql="INSERT INTO huffman_code(history_id,character_value,code_value) VALUES(?,?,?)";
        try(Connection c=db.open();PreparedStatement p=c.prepareStatement(sql)){for(var e:map.entrySet()){p.setLong(1,id);p.setInt(2,e.getKey());p.setString(3,e.getValue());p.addBatch();}p.executeBatch();}
        catch(SQLException e){throw new DatabaseException("Could not save Huffman codes: "+e.getMessage(),e);}}
}
class HistoryRepository {
    private final DbConnectionFactory db; HistoryRepository(AppConfig c){db=new DbConnectionFactory(c);}
    List<CompressionHistory> recent(int limit){List<CompressionHistory> list=new ArrayList<>();
        try(Connection c=db.open();PreparedStatement p=c.prepareStatement("SELECT * FROM compression_history ORDER BY id DESC LIMIT ?")){p.setInt(1,limit);try(ResultSet r=p.executeQuery()){while(r.next()){CompressionHistory h=new CompressionHistory();h.id=r.getLong("id");h.input=r.getString("input_file");h.output=r.getString("output_file");h.originalBytes=r.getLong("original_bytes");h.compressedBytes=r.getLong("compressed_bytes");h.createdAt=r.getTimestamp("created_at").toLocalDateTime();list.add(h);}}}
        catch(SQLException e){throw new DatabaseException("Could not load history: "+e.getMessage(),e);}return list;}
}

class CompressionService {
    private final FileService files;private final HuffmanCodec codec;private final CompressionRepository history;private final FrequencyRepository frequencies;private final CodeRepository codes;private final CompressionFileFormat format=new CompressionFileFormat();
    CompressionService(FileService f,HuffmanCodec c,CompressionRepository h,FrequencyRepository r,CodeRepository codes){files=f;codec=c;history=h;frequencies=r;this.codes=codes;}
    CompressionResult compress(Path source,Path destination)throws IOException{
        if(source.toAbsolutePath().normalize().equals(destination.toAbsolutePath().normalize()))throw new ValidationException("Input and output paths must be different.");
        String text=files.readText(source);EncodedText encoded=codec.encode(text);byte[] archive=format.pack(encoded);files.writeBytes(destination,archive);
        FileContents saved=format.unpack(files.readBytes(destination));
        String restored=codec.decode(saved.frequencies,saved.payload,saved.count);
        boolean verified=text.equals(restored);
        if(!verified)throw new IOException("Round-trip verification failed: restored text does not match the input.");
        long id=history.save(source.toString(),destination.toString(),Files.size(source),archive.length);frequencies.save(id,encoded.frequencies);codes.save(id,encoded.codes);
        return new CompressionResult(id,Files.size(source),archive.length,encoded.codes,encoded.frequencies,verified);
    }
}
class DecompressionService {
    private final FileService files;private final HuffmanCodec codec;private final CompressionFileFormat format=new CompressionFileFormat();
    DecompressionService(FileService f,HuffmanCodec c){files=f;codec=c;}
    DecompressionResult decompress(Path source,Path destination)throws IOException{
        if(source.toAbsolutePath().normalize().equals(destination.toAbsolutePath().normalize()))throw new ValidationException("Input and output paths must be different.");
        FileContents f=format.unpack(files.readBytes(source));String text=codec.decode(f.frequencies,f.payload,f.count);files.writeText(destination,text);return new DecompressionResult(destination,Files.size(destination));
    }
}
class ReportService {
    private final HistoryRepository history;ReportService(HistoryRepository h){history=h;}
    void printRecent(){List<CompressionHistory> rows=history.recent(20);if(rows.isEmpty()){System.out.println("No compression history yet.");return;}
        System.out.println("ID | Date | Original | Compressed | Saved | Input");
        rows.stream().forEach(h->{double saved=h.originalBytes==0?0:(1.0-(double)h.compressedBytes/h.originalBytes)*100;System.out.printf("%d | %s | %d | %d | %.2f%% | %s%n",h.id,h.createdAt,h.originalBytes,h.compressedBytes,saved,h.input);});}
}

class EdgeCaseDemo {
    private final HuffmanCodec codec=new HuffmanCodec();
    void run() {
        System.out.println("\n=== HUFFMAN EDGE-CASE EXAMPLES ===");
        show("Empty text","");
        show("One character","Z");
        show("Repeated character","ZZZZZZZZ");
        show("Normal text","BANANA BANDANA");
        System.out.println("These examples verify the coding/decoding logic; they do not create files or MySQL history.");
    }
    private void show(String label,String input) {
        EncodedText encoded=codec.encode(input);
        String restored=codec.decode(encoded.frequencies,encoded.payload,encoded.charCount);
        System.out.println("\n"+label+": input="+(input.isEmpty()?"<empty>":"\""+input+"\"")+", unique characters="+encoded.frequencies.size());
        String frequencies=encoded.frequencies.isEmpty()?"<none>":encoded.frequencies.entrySet().stream().map(e->printable(e.getKey())+"="+e.getValue()).collect(Collectors.joining("  "));
        String codes=encoded.codes.isEmpty()?"<none>":encoded.codes.entrySet().stream().map(e->printable(e.getKey())+"="+e.getValue()).collect(Collectors.joining("  "));
        System.out.println("Frequencies: "+frequencies);
        System.out.println("Codes: "+codes);
        System.out.println("Decoded text: "+(restored.isEmpty()?"<empty>":"\""+restored+"\"")+" | Match: "+input.equals(restored));
    }
    private String printable(char c) { return Character.isISOControl(c)?String.format("U+%04X",(int)c):"'"+c+"'"; }
}
