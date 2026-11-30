package com.music;

import javazoom.jl.player.Player;

import javax.sound.sampled.*;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicSliderUI;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.sql.*;
import java.util.*;
import java.util.List;

public class MusicApp extends JFrame {

    record Song(int id, String title, String artist, String album, int seconds, String audioPath) {
        String time() {
            return "%d:%02d".formatted(seconds / 60, seconds % 60);
        }

        public String toString() {
            return title + " — " + artist;
        }
    }

    record Playlist(int id, String name) {
        public String toString() {
            return name;
        }
    }

    // Database configuration
    private static final String CONFIG_FILE = "db.properties";
    private static String url = System.getenv().getOrDefault("MUSIC_DB_URL", "jdbc:mysql://localhost:3306/music_playlist");
    private static String user = System.getenv().getOrDefault("MUSIC_DB_USER", "root");
    private static String password = System.getenv().getOrDefault("MUSIC_DB_PASSWORD", "");

    private static void loadConfig() {
        String envPass = System.getenv("MUSIC_DB_PASSWORD");
        if (envPass != null && !envPass.isEmpty()) {
            password = envPass;
            return;
        }
        File file = new File(CONFIG_FILE);
        if (file.exists()) {
            try (FileInputStream fis = new FileInputStream(file)) {
                Properties props = new Properties();
                props.load(fis);
                if (props.containsKey("db.password")) {
                    password = props.getProperty("db.password");
                }
                if (props.containsKey("db.user")) {
                    user = props.getProperty("db.user");
                }
                if (props.containsKey("db.url")) {
                    url = props.getProperty("db.url");
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static void saveConfig(String pass) {
        try {
            Properties props = new Properties();
            props.setProperty("db.url", url);
            props.setProperty("db.user", user);
            props.setProperty("db.password", pass);
            try (FileOutputStream fos = new FileOutputStream(CONFIG_FILE)) {
                props.store(fos, "MelodyDesk Database Configuration");
            }
        } catch (Exception ignored) {
        }
    }

    private static boolean testConnection() {
        try (Connection c = DriverManager.getConnection(url, user, password)) {
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    private static boolean promptForPassword() {
        JPanel p = new JPanel(new GridLayout(0, 1, 6, 6));
        p.add(new JLabel("MySQL connection requires password for user '" + user + "'."));
        p.add(new JLabel("Enter your MySQL password:"));
        JPasswordField passField = new JPasswordField(18);
        p.add(passField);
        JCheckBox saveCheck = new JCheckBox("Remember password in db.properties (auto-login next time)", true);
        p.add(saveCheck);

        int res = JOptionPane.showConfirmDialog(null, p, "MySQL Database Login", JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (res == JOptionPane.OK_OPTION) {
            String entered = new String(passField.getPassword());
            password = entered;
            if (saveCheck.isSelected()) {
                saveConfig(entered);
            }
            return true;
        }
        return false;
    }

    // Spotify-inspired Dark Palette
    private final Color bgMain = new Color(18, 18, 18);
    private final Color bgSidebar = new Color(0, 0, 0);
    private final Color bgPlayer = new Color(24, 24, 24);
    private final Color cardBg = new Color(30, 30, 30);
    private final Color spotifyGreen = new Color(29, 185, 84);
    private final Color textPrimary = Color.WHITE;
    private final Color textMuted = new Color(179, 179, 179);
    private final Color sliderTrack = new Color(77, 77, 77);

    // Data models
    private final DefaultTableModel model = new DefaultTableModel(new String[]{"#", "TITLE", "ARTIST", "ALBUM", "DURATION", "AUDIO"}, 0) {
        public boolean isCellEditable(int r, int c) {
            return false;
        }
    };
    private final JTable table = new JTable(model);
    private final JComboBox<Playlist> playlistBox = new JComboBox<>();
    private final JTextField search = new JTextField(16);
    private final List<Song> visible = new ArrayList<>();
    private final List<Song> queue = new ArrayList<>();
    private int current = -1;

    // Playback state
    private boolean isPlaying = false;
    private boolean isPaused = false;
    private boolean shuffle = false;
    private boolean repeat = false;
    private boolean showingLibrary = true;
    private boolean showTimeRemaining = true;
    private int currentElapsedSeconds = 0;
    private Song activeSong = null;

    // UI - Bottom Spotify Player Elements
    private final JLabel trackTitleLabel = new JLabel("No song playing");
    private final JLabel trackArtistLabel = new JLabel("Select a song to start listening");
    private final JPanel artworkBox = new JPanel();
    private final JButton likeBtn = new JButton("♡");

    // Crisp Custom Vector Buttons for Playback
    private final PlayPauseButton playPauseBtn = new PlayPauseButton();
    private final NavButton prevBtn = new NavButton(false);
    private final NavButton nextBtn = new NavButton(true);
    private final ModeButton shuffleBtn = new ModeButton("⇄", "Shuffle Mode");
    private final ModeButton repeatBtn = new ModeButton("🔁", "Repeat Track");

    private final JLabel timeElapsedLabel = new JLabel("0:00");
    private final JLabel timeDurationLabel = new JLabel("0:00");
    private final JSlider progressSlider = new JSlider(0, 100, 0);
    private final JSlider volumeSlider = new JSlider(0, 100, 80);
    private final JLabel status = new JLabel("Ready");

    // Audio Engine & Progress Timer
    private final javax.swing.Timer progressTimer;
    private Thread audioThread = null;
    private Player mp3Player = null;
    private InputStream currentAudioStream = null;
    private float currentGain = 0.0f; // in dB

    private final Random random = new Random();

    private Connection db() throws SQLException {
        return DriverManager.getConnection(url, user, password);
    }

    private void ensureSchemaUpdates() {
        try {
            // Auto-create database if it does not exist
            try (Connection rootConn = DriverManager.getConnection("jdbc:mysql://localhost:3306/?allowPublicKeyRetrieval=true&useSSL=false", user, password);
                 Statement st = rootConn.createStatement()) {
                st.executeUpdate("CREATE DATABASE IF NOT EXISTS music_playlist CHARACTER SET utf8mb4");
            } catch (Exception ignored) {
            }

            // Auto-create tables if they do not exist
            try (Connection c = db(); Statement s = c.createStatement()) {
                s.executeUpdate("CREATE TABLE IF NOT EXISTS songs (" +
                        "id INT AUTO_INCREMENT PRIMARY KEY," +
                        "title VARCHAR(160) NOT NULL," +
                        "artist VARCHAR(160) NOT NULL," +
                        "album VARCHAR(160) NOT NULL," +
                        "duration INT NOT NULL," +
                        "audio_path VARCHAR(500) NULL," +
                        "is_favorite TINYINT NOT NULL DEFAULT 0)");
                s.executeUpdate("CREATE TABLE IF NOT EXISTS playlists (" +
                        "id INT AUTO_INCREMENT PRIMARY KEY," +
                        "name VARCHAR(100) NOT NULL UNIQUE)");
                s.executeUpdate("CREATE TABLE IF NOT EXISTS playlist_songs (" +
                        "playlist_id INT NOT NULL," +
                        "song_id INT NOT NULL," +
                        "position INT NOT NULL DEFAULT 0," +
                        "PRIMARY KEY(playlist_id, song_id)," +
                        "FOREIGN KEY(playlist_id) REFERENCES playlists(id) ON DELETE CASCADE," +
                        "FOREIGN KEY(song_id) REFERENCES songs(id) ON DELETE CASCADE)");
                s.executeUpdate("CREATE TABLE IF NOT EXISTS play_history (" +
                        "id BIGINT AUTO_INCREMENT PRIMARY KEY," +
                        "song_id INT NOT NULL," +
                        "played_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP," +
                        "FOREIGN KEY(song_id) REFERENCES songs(id) ON DELETE CASCADE)");

                s.executeUpdate("INSERT IGNORE INTO playlists(id, name) VALUES(1, 'Favorites'), (2, 'Chill Vibes'), (3, 'Workout')");

                // Seed songs (all 40 songs, only inserting ones that don't already exist!)
                s.executeUpdate("""
                    INSERT INTO songs(title, artist, album, duration) SELECT seed.title, seed.artist, seed.album, seed.duration FROM (
                     SELECT 'Blinding Lights' title, 'The Weeknd' artist, 'After Hours' album, 200 duration UNION ALL
                     SELECT 'Shape of You', 'Ed Sheeran', 'Divide', 234 UNION ALL
                     SELECT 'Levitating', 'Dua Lipa', 'Future Nostalgia', 203 UNION ALL
                     SELECT 'Perfect', 'Ed Sheeran', 'Divide', 263 UNION ALL
                     SELECT 'Believer', 'Imagine Dragons', 'Evolve', 204 UNION ALL
                     SELECT 'Starboy', 'The Weeknd', 'Starboy', 230 UNION ALL
                     SELECT 'As It Was', 'Harry Styles', 'Harry''s House', 167 UNION ALL
                     SELECT 'Heat Waves', 'Glass Animals', 'Dreamland', 239 UNION ALL
                     SELECT 'Kesariya', 'Arijit Singh', 'Brahmastra', 268 UNION ALL
                     SELECT 'Tum Hi Ho', 'Arijit Singh', 'Aashiqui 2', 262 UNION ALL
                     SELECT 'Chaleya', 'Arijit Singh', 'Jawan', 200 UNION ALL
                     SELECT 'Apna Bana Le', 'Arijit Singh', 'Bhediya', 261 UNION ALL
                     SELECT 'Heeriye', 'Jasleen Royal', 'Heeriye', 194 UNION ALL
                     SELECT 'Excuses', 'AP Dhillon', 'Hidden Gems', 176 UNION ALL
                     SELECT 'Brown Munde', 'AP Dhillon', 'Brown Munde', 255 UNION ALL
                     SELECT 'Lover', 'Diljit Dosanjh', 'MoonChild Era', 190 UNION ALL
                     SELECT 'Hass Hass', 'Diljit Dosanjh', 'Hass Hass', 160 UNION ALL
                     SELECT 'Night Changes', 'One Direction', 'Four', 226 UNION ALL
                     SELECT 'Senorita', 'Shawn Mendes', 'Senorita', 191 UNION ALL
                     SELECT 'Counting Stars', 'OneRepublic', 'Native', 257 UNION ALL
                     SELECT 'Raataan Lambiyan', 'Jubin Nautiyal', 'Shershaah', 230 UNION ALL
                     SELECT 'Ghungroo', 'Arijit Singh', 'War', 302 UNION ALL
                     SELECT 'Tera Ban Jaunga', 'Akhil Sachdeva', 'Kabir Singh', 236 UNION ALL
                     SELECT 'Pasoori Nu', 'Arijit Singh', 'Satyaprem Ki Katha', 230 UNION ALL
                     SELECT 'Illuminati', 'Sushin Shyam', 'Aavesham', 193 UNION ALL
                     SELECT 'Ve Kamleya', 'Arijit Singh', 'Rocky Aur Rani Kii Prem Kahaani', 247 UNION ALL
                     SELECT 'Pehle Bhi Main', 'Vishal Mishra', 'Animal', 250 UNION ALL
                     SELECT 'Softly', 'Karan Aujla', 'Making Memories', 155 UNION ALL
                     SELECT 'Winning Speech', 'Karan Aujla', 'Four Me', 213 UNION ALL
                     SELECT 'Admiring You', 'Karan Aujla', 'Making Memories', 214 UNION ALL
                     SELECT 'GOAT', 'Diljit Dosanjh', 'G.O.A.T.', 223 UNION ALL
                     SELECT 'Lemonade', 'Diljit Dosanjh', 'Drive Thru', 174 UNION ALL
                     SELECT 'Insane', 'AP Dhillon', 'Insane', 206 UNION ALL
                     SELECT 'With You', 'AP Dhillon', 'With You', 154 UNION ALL
                     SELECT 'Save Your Tears', 'The Weeknd', 'After Hours', 215 UNION ALL
                     SELECT 'Stay', 'The Kid LAROI', 'F*CK LOVE 3', 141 UNION ALL
                     SELECT 'Watermelon Sugar', 'Harry Styles', 'Fine Line', 174 UNION ALL
                     SELECT 'Bad Guy', 'Billie Eilish', 'When We All Fall Asleep', 194 UNION ALL
                     SELECT 'Flowers', 'Miley Cyrus', 'Endless Summer Vacation', 200 UNION ALL
                     SELECT 'Viva La Vida', 'Coldplay', 'Viva La Vida', 242
                    ) seed WHERE NOT EXISTS(SELECT 1 FROM songs s WHERE s.title=seed.title AND s.artist=seed.artist)
                """);

                s.executeUpdate("INSERT IGNORE INTO playlist_songs(playlist_id, song_id, position) SELECT 1, id, id FROM songs WHERE artist IN ('Arijit Singh', 'The Weeknd', 'Diljit Dosanjh')");
                s.executeUpdate("INSERT IGNORE INTO playlist_songs(playlist_id, song_id, position) SELECT 2, id, id FROM songs WHERE artist IN ('Ed Sheeran', 'Jasleen Royal', 'Harry Styles', 'Jubin Nautiyal', 'Coldplay')");
                s.executeUpdate("INSERT IGNORE INTO playlist_songs(playlist_id, song_id, position) SELECT 3, id, id FROM songs WHERE artist IN ('Imagine Dragons', 'Dua Lipa', 'OneRepublic', 'AP Dhillon', 'Karan Aujla')");
            }
        } catch (Exception ex) {
            System.err.println("Database initialization notice: " + ex.getMessage());
        }
    }

    private JButton button(String name, Runnable task) {
        JButton b = new JButton(name);
        b.setFocusPainted(false);
        b.setBackground(cardBg);
        b.setForeground(textPrimary);
        b.setFont(new Font("Segoe UI", Font.BOLD, 12));
        b.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(60, 60, 60), 1),
                BorderFactory.createEmptyBorder(6, 12, 6, 12)
        ));
        b.setCursor(new Cursor(Cursor.HAND_CURSOR));
        b.addMouseListener(new MouseAdapter() {
            public void mouseEntered(MouseEvent e) {
                b.setBackground(new Color(45, 45, 45));
            }
            public void mouseExited(MouseEvent e) {
                b.setBackground(cardBg);
            }
        });
        b.addActionListener(e -> task.run());
        return b;
    }

    private void error(Exception ex) {
        JOptionPane.showMessageDialog(this, ex.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
        status.setText("Error: " + ex.getMessage());
    }

    private void runSQL(SQLTask task) {
        try {
            task.run();
        } catch (Exception ex) {
            error(ex);
        }
    }

    @FunctionalInterface
    interface SQLTask {
        void run() throws Exception;
    }

    private void loadPlaylists() throws SQLException {
        int previous = playlistBox.getSelectedItem() instanceof Playlist p ? p.id() : -1;
        playlistBox.removeAllItems();
        try (Connection c = db();
             PreparedStatement ps = c.prepareStatement("SELECT id, name FROM playlists ORDER BY name");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                playlistBox.addItem(new Playlist(rs.getInt(1), rs.getString(2)));
            }
        }
        for (int i = 0; i < playlistBox.getItemCount(); i++) {
            if (playlistBox.getItemAt(i).id() == previous) {
                playlistBox.setSelectedIndex(i);
                break;
            }
        }
    }

    private void loadSongs() throws SQLException {
        visible.clear();
        model.setRowCount(0);
        String term = "%" + search.getText().trim().toLowerCase(Locale.ROOT) + "%";
        String sql;
        if (showingLibrary) {
            sql = "SELECT id, title, artist, album, duration, audio_path FROM songs " +
                  "WHERE LOWER(title) LIKE ? OR LOWER(artist) LIKE ? OR LOWER(album) LIKE ? ORDER BY id";
        } else {
            sql = "SELECT s.id, s.title, s.artist, s.album, s.duration, s.audio_path FROM songs s " +
                  "JOIN playlist_songs ps ON s.id=ps.song_id WHERE ps.playlist_id=? " +
                  "AND (LOWER(s.title) LIKE ? OR LOWER(s.artist) LIKE ? OR LOWER(s.album) LIKE ?) ORDER BY ps.position, s.id";
        }

        try (Connection c = db(); PreparedStatement ps = c.prepareStatement(sql)) {
            int pos = 1;
            if (!showingLibrary) {
                Playlist p = (Playlist) playlistBox.getSelectedItem();
                if (p == null) return;
                ps.setInt(pos++, p.id());
            }
            ps.setString(pos++, term);
            ps.setString(pos++, term);
            ps.setString(pos, term);

            try (ResultSet rs = ps.executeQuery()) {
                int index = 1;
                while (rs.next()) {
                    String audioPath = rs.getString(6);
                    Song s = new Song(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5), audioPath);
                    visible.add(s);
                    String audioStatus = (audioPath != null && !audioPath.isBlank()) ? "✔ Local MP3" : "♫ Tone/Preview";
                    model.addRow(new Object[]{index++, s.title(), s.artist(), s.album(), s.time(), audioStatus});
                }
            }
        }
        status.setText((showingLibrary ? "Music Library" : "Playlist") + " • " + visible.size() + " songs");
    }

    private Song selected() {
        int row = table.getSelectedRow();
        if (row < 0) return null;
        int m = table.convertRowIndexToModel(row);
        return m < visible.size() ? visible.get(m) : null;
    }

    private Song requireSelected() {
        Song s = selected();
        if (s == null) JOptionPane.showMessageDialog(this, "Select a song from the list first.");
        return s;
    }

    private Playlist requirePlaylist() {
        Playlist p = (Playlist) playlistBox.getSelectedItem();
        if (p == null) JOptionPane.showMessageDialog(this, "Please select or create a playlist first.");
        return p;
    }

    // ==================== AUDIO PLAYBACK ENGINE ====================

    private void stopCurrentAudio() {
        if (mp3Player != null) {
            try {
                mp3Player.close();
            } catch (Exception ignored) {
            }
            mp3Player = null;
        }
        if (currentAudioStream != null) {
            try {
                currentAudioStream.close();
            } catch (Exception ignored) {
            }
            currentAudioStream = null;
        }
        if (audioThread != null && audioThread.isAlive()) {
            audioThread.interrupt();
            audioThread = null;
        }
        isPlaying = false;
        isPaused = false;
        playPauseBtn.setPlaying(false);
    }

    private void playSong(Song song, int startSecond) {
        if (song == null) return;
        stopCurrentAudio();

        activeSong = song;
        currentElapsedSeconds = Math.max(0, startSecond);

        // Update queue
        if (!queue.contains(song)) {
            queue.clear();
            queue.addAll(visible);
        }
        current = queue.indexOf(song);

        // Update UI info
        trackTitleLabel.setText(song.title());
        trackArtistLabel.setText(song.artist() + " • " + song.album());
        progressSlider.setMaximum(Math.max(1, song.seconds()));
        progressSlider.setValue(currentElapsedSeconds);
        updateDurationLabels();
        playPauseBtn.setPlaying(true);
        isPlaying = true;
        isPaused = false;

        // Log to play_history in DB
        new Thread(() -> {
            try (Connection c = db();
                 PreparedStatement ps = c.prepareStatement("INSERT INTO play_history(song_id) VALUES(?)")) {
                ps.setInt(1, song.id());
                ps.executeUpdate();
            } catch (Exception ignored) {
            }
        }).start();

        // Start progress timer
        progressTimer.restart();

        // Start real audio in background thread
        audioThread = new Thread(() -> {
            File localFile = (song.audioPath() != null) ? new File(song.audioPath()) : null;
            if (localFile != null && localFile.exists() && localFile.getName().toLowerCase().endsWith(".mp3")) {
                try {
                    currentAudioStream = new BufferedInputStream(new FileInputStream(localFile));
                    if (startSecond > 0 && song.seconds() > 0) {
                        long totalBytes = localFile.length();
                        long skipBytes = (long) ((double) startSecond / song.seconds() * totalBytes);
                        if (skipBytes > 0) currentAudioStream.skip(skipBytes);
                    }
                    mp3Player = new Player(currentAudioStream);
                    status.setText("Playing: " + song.title() + " (" + localFile.getName() + ")");
                    mp3Player.play();
                } catch (Exception ex) {
                    if (isPlaying) {
                        status.setText("Playback interrupted: " + ex.getMessage());
                    }
                }
            } else {
                status.setText("Playing: " + song.title() + " (Audible Preview Mode • Link MP3 for full track)");
                playAudibleTonePattern(song.seconds() - startSecond);
            }
        }, "AudioPlaybackThread");
        audioThread.setDaemon(true);
        audioThread.start();
    }

    private void playAudibleTonePattern(int durationSeconds) {
        try {
            AudioFormat format = new AudioFormat(44100, 16, 1, true, false);
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);
            if (!AudioSystem.isLineSupported(info)) return;

            try (SourceDataLine line = (SourceDataLine) AudioSystem.getLine(info)) {
                line.open(format, 4410);
                line.start();
                setLineGain(line, currentGain);

                double[] chordFreqs = {261.63, 329.63, 392.00, 440.00, 349.23, 392.00, 523.25};
                byte[] buffer = new byte[2205]; // 50ms chunks
                int totalChunks = durationSeconds * 20;

                for (int chunk = 0; chunk < totalChunks && isPlaying; chunk++) {
                    if (isPaused) {
                        try {
                            Thread.sleep(100);
                        } catch (InterruptedException ie) {
                            break;
                        }
                        chunk--;
                        continue;
                    }
                    double freq = chordFreqs[(chunk / 16) % chordFreqs.length];
                    double volume = 0.20;
                    for (int i = 0; i < buffer.length / 2; i++) {
                        double time = (chunk * buffer.length / 2 + i) / 44100.0;
                        double sample = (Math.sin(2 * Math.PI * freq * time) * 0.7
                                + Math.sin(2 * Math.PI * (freq * 2) * time) * 0.2
                                + Math.sin(2 * Math.PI * (freq * 3) * time) * 0.1) * volume;
                        short val = (short) (sample * 32767);
                        buffer[2 * i] = (byte) (val & 0xFF);
                        buffer[2 * i + 1] = (byte) ((val >> 8) & 0xFF);
                    }
                    line.write(buffer, 0, buffer.length);
                }
                line.drain();
            }
        } catch (Exception ignored) {
        }
    }

    private void togglePlayPause() {
        if (activeSong == null) {
            Song s = selected();
            if (s != null) {
                playSong(s, 0);
            } else if (!visible.isEmpty()) {
                playSong(visible.get(0), 0);
            }
            return;
        }

        if (isPlaying) {
            // Pause
            isPlaying = false;
            isPaused = true;
            progressTimer.stop();
            playPauseBtn.setPlaying(false);
            status.setText("Paused: " + activeSong.title());
            if (mp3Player != null) {
                try {
                    mp3Player.close();
                } catch (Exception ignored) {
                }
                mp3Player = null;
            }
        } else if (isPaused) {
            // Resume
            playSong(activeSong, currentElapsedSeconds);
            status.setText("Resumed: " + activeSong.title());
        } else {
            playSong(activeSong, 0);
        }
    }

    private void navigate(int direction) {
        if (queue.isEmpty()) {
            queue.clear();
            queue.addAll(visible);
            current = -1;
        }
        if (queue.isEmpty()) return;

        if (shuffle && direction > 0 && queue.size() > 1) {
            int next;
            do {
                next = random.nextInt(queue.size());
            } while (next == current);
            current = next;
        } else {
            current = (current + direction + queue.size()) % queue.size();
        }
        playSong(queue.get(current), 0);
    }

    private void updateDurationLabels() {
        if (activeSong == null) return;
        int total = activeSong.seconds();
        int elapsed = currentElapsedSeconds;

        timeElapsedLabel.setText("%d:%02d".formatted(elapsed / 60, elapsed % 60));

        if (showTimeRemaining) {
            int left = Math.max(0, total - elapsed);
            timeDurationLabel.setText("-%d:%02d".formatted(left / 60, left % 60));
        } else {
            timeDurationLabel.setText("%d:%02d".formatted(total / 60, total % 60));
        }
    }

    private void setLineGain(SourceDataLine line, float gainDb) {
        try {
            if (line.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                FloatControl control = (FloatControl) line.getControl(FloatControl.Type.MASTER_GAIN);
                float val = Math.max(control.getMinimum(), Math.min(gainDb, control.getMaximum()));
                control.setValue(val);
            }
        } catch (Exception ignored) {
        }
    }

    private void linkLocalAudioFile() {
        Song s = activeSong != null ? activeSong : requireSelected();
        if (s == null) return;

        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Select MP3 audio file for: " + s.title());
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Audio Files (*.mp3, *.wav)", "mp3", "wav"));
        int res = chooser.showOpenDialog(this);
        if (res == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            try (Connection c = db();
                 PreparedStatement ps = c.prepareStatement("UPDATE songs SET audio_path=? WHERE id=?")) {
                ps.setString(1, file.getAbsolutePath());
                ps.setInt(2, s.id());
                ps.executeUpdate();
                status.setText("Linked audio file to '" + s.title() + "'");
                loadSongs();
                if (activeSong != null && activeSong.id() == s.id()) {
                    Song updated = new Song(s.id(), s.title(), s.artist(), s.album(), s.seconds(), file.getAbsolutePath());
                    playSong(updated, currentElapsedSeconds);
                }
            } catch (SQLException ex) {
                error(ex);
            }
        }
    }

    // ==================== PLAYLIST & MEMBERSHIP ====================

    private void modifyMembership(boolean add) throws SQLException {
        Song s = requireSelected();
        Playlist p = requirePlaylist();
        if (s == null || p == null) return;
        String sql = add
                ? "INSERT IGNORE INTO playlist_songs(playlist_id,song_id,position) VALUES(?,?,(SELECT COALESCE(MAX(x.pos),0)+1 FROM (SELECT position pos FROM playlist_songs WHERE playlist_id=?) x))"
                : "DELETE FROM playlist_songs WHERE playlist_id=? AND song_id=?";
        try (Connection c = db(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, p.id());
            ps.setInt(2, s.id());
            if (add) ps.setInt(3, p.id());
            int n = ps.executeUpdate();
            status.setText(n > 0 ? (add ? "Added to " : "Removed from ") + p.name() : "No change (already in playlist / not found)");
        }
        if (!showingLibrary) loadSongs();
    }

    private void newPlaylist() throws SQLException {
        String name = JOptionPane.showInputDialog(this, "Enter Playlist Name:");
        if (name == null) return;
        name = name.trim();
        if (name.isEmpty()) throw new IllegalArgumentException("Playlist name cannot be empty");
        try (Connection c = db(); PreparedStatement ps = c.prepareStatement("INSERT INTO playlists(name) VALUES(?)")) {
            ps.setString(1, name);
            ps.executeUpdate();
        }
        loadPlaylists();
        status.setText("Created playlist: " + name);
    }

    private void recent() throws SQLException {
        StringBuilder sb = new StringBuilder();
        try (Connection c = db();
             PreparedStatement ps = c.prepareStatement("SELECT s.title, s.artist, h.played_at FROM play_history h JOIN songs s ON s.id=h.song_id ORDER BY h.id DESC LIMIT 20");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                sb.append("♫ ").append(rs.getString(1)).append(" — ").append(rs.getString(2)).append("   [").append(rs.getTimestamp(3)).append("]\n");
            }
        }
        JTextArea area = new JTextArea(sb.length() == 0 ? "No songs played yet." : sb.toString(), 16, 50);
        area.setBackground(bgPlayer);
        area.setForeground(textPrimary);
        area.setFont(new Font("Consolas", Font.PLAIN, 12));
        area.setEditable(false);
        JOptionPane.showMessageDialog(this, new JScrollPane(area), "Recently Played History", JOptionPane.PLAIN_MESSAGE);
    }

    private void sort() {
        String[] choices = {"Title A-Z", "Artist A-Z", "Duration (Shortest)", "Duration (Longest)", "Album A-Z"};
        String choice = (String) JOptionPane.showInputDialog(this, "Sort songs by:", "Sort", JOptionPane.QUESTION_MESSAGE, null, choices, choices[0]);
        if (choice == null) return;
        Comparator<Song> cmp = switch (choice) {
            case "Artist A-Z" -> Comparator.comparing(Song::artist, String.CASE_INSENSITIVE_ORDER);
            case "Duration (Shortest)" -> Comparator.comparingInt(Song::seconds);
            case "Duration (Longest)" -> Comparator.comparingInt(Song::seconds).reversed();
            case "Album A-Z" -> Comparator.comparing(Song::album, String.CASE_INSENSITIVE_ORDER);
            default -> Comparator.comparing(Song::title, String.CASE_INSENSITIVE_ORDER);
        };
        visible.sort(cmp);
        model.setRowCount(0);
        int idx = 1;
        for (Song s : visible) {
            String audioStatus = (s.audioPath() != null && !s.audioPath().isBlank()) ? "✔ Local MP3" : "♫ Tone/Preview";
            model.addRow(new Object[]{idx++, s.title(), s.artist(), s.album(), s.time(), audioStatus});
        }
        status.setText("Sorted by " + choice);
    }

    private void addLibrarySong() throws SQLException {
        JTextField title = new JTextField(), artist = new JTextField(), album = new JTextField(), duration = new JTextField();
        Object[] fields = {"Title:", title, "Artist:", artist, "Album:", album, "Duration in seconds:", duration};
        if (JOptionPane.showConfirmDialog(this, fields, "Add Song to Library", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        if (title.getText().isBlank() || artist.getText().isBlank() || album.getText().isBlank()) {
            throw new IllegalArgumentException("All fields are required");
        }
        int sec = Integer.parseInt(duration.getText().trim());
        if (sec <= 0) throw new IllegalArgumentException("Duration must be positive");
        try (Connection c = db(); PreparedStatement ps = c.prepareStatement("INSERT INTO songs(title,artist,album,duration) VALUES(?,?,?,?)")) {
            ps.setString(1, title.getText().trim());
            ps.setString(2, artist.getText().trim());
            ps.setString(3, album.getText().trim());
            ps.setInt(4, sec);
            ps.executeUpdate();
        }
        showingLibrary = true;
        loadSongs();
    }

    private void deleteLibrarySong() throws SQLException {
        Song s = requireSelected();
        if (s == null) return;
        if (JOptionPane.showConfirmDialog(this, "Delete '" + s.title() + "' from library and all playlists?", "Confirm Delete", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
        try (Connection c = db(); PreparedStatement ps = c.prepareStatement("DELETE FROM songs WHERE id=?")) {
            ps.setInt(1, s.id());
            ps.executeUpdate();
        }
        queue.clear();
        current = -1;
        loadSongs();
    }

    // ==================== CRISP CUSTOM VECTOR BUTTONS ====================

    // Circular Play / Pause Button with Crisp Vector Graphics
    static class PlayPauseButton extends JButton {
        private boolean isPlaying = false;
        private boolean hovering = false;

        public PlayPauseButton() {
            setPreferredSize(new Dimension(44, 44));
            setMinimumSize(new Dimension(44, 44));
            setMaximumSize(new Dimension(44, 44));
            setFocusPainted(false);
            setBorderPainted(false);
            setContentAreaFilled(false);
            setCursor(new Cursor(Cursor.HAND_CURSOR));
            setToolTipText("Play / Pause (Space)");

            addMouseListener(new MouseAdapter() {
                public void mouseEntered(MouseEvent e) {
                    hovering = true;
                    repaint();
                }

                public void mouseExited(MouseEvent e) {
                    hovering = false;
                    repaint();
                }
            });
        }

        public void setPlaying(boolean playing) {
            this.isPlaying = playing;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int size = 40;
            int x = (getWidth() - size) / 2;
            int y = (getHeight() - size) / 2;

            // Background solid circle: White (or Spotify green on hover)
            g2.setColor(hovering ? new Color(30, 215, 96) : Color.WHITE);
            g2.fillOval(x, y, size, size);

            // Icon: Solid Pitch Black
            g2.setColor(Color.BLACK);

            if (!isPlaying) {
                // Crisp Play Triangle (optically centered)
                int tx = x + size / 2;
                int ty = y + size / 2;
                int h = 16;
                Polygon triangle = new Polygon();
                triangle.addPoint(tx - 4, ty - h / 2);
                triangle.addPoint(tx + 8, ty);
                triangle.addPoint(tx - 4, ty + h / 2);
                g2.fillPolygon(triangle);
            } else {
                // Crisp Pause Bars (two rounded vertical bars)
                int barWidth = 4;
                int barHeight = 16;
                int cx = x + size / 2;
                int cy = y + size / 2 - barHeight / 2;
                g2.fillRoundRect(cx - 6, cy, barWidth, barHeight, 2, 2);
                g2.fillRoundRect(cx + 2, cy, barWidth, barHeight, 2, 2);
            }

            g2.dispose();
        }
    }

    // Previous / Next Buttons with Crisp Vector Graphics
    static class NavButton extends JButton {
        private final boolean isNext;
        private boolean hovering = false;

        public NavButton(boolean isNext) {
            this.isNext = isNext;
            setPreferredSize(new Dimension(38, 38));
            setMinimumSize(new Dimension(38, 38));
            setMaximumSize(new Dimension(38, 38));
            setFocusPainted(false);
            setBorderPainted(false);
            setContentAreaFilled(false);
            setCursor(new Cursor(Cursor.HAND_CURSOR));
            setToolTipText(isNext ? "Next Song" : "Previous Song");

            addMouseListener(new MouseAdapter() {
                public void mouseEntered(MouseEvent e) {
                    hovering = true;
                    repaint();
                }

                public void mouseExited(MouseEvent e) {
                    hovering = false;
                    repaint();
                }
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int cx = getWidth() / 2;
            int cy = getHeight() / 2;

            // Subtle circular hover background
            if (hovering) {
                g2.setColor(new Color(55, 55, 55));
                g2.fillOval(cx - 16, cy - 16, 32, 32);
            }

            // High contrast bright white icon
            g2.setColor(hovering ? Color.WHITE : new Color(210, 210, 210));

            int h = 14;
            int barW = 3;

            if (isNext) {
                // Next: Triangle pointing Right + Vertical Bar ( ▶| )
                Polygon triangle = new Polygon();
                triangle.addPoint(cx - 7, cy - h / 2);
                triangle.addPoint(cx + 3, cy);
                triangle.addPoint(cx - 7, cy + h / 2);
                g2.fillPolygon(triangle);
                g2.fillRoundRect(cx + 4, cy - h / 2, barW, h, 1, 1);
            } else {
                // Previous: Vertical Bar + Triangle pointing Left ( |◀ )
                g2.fillRoundRect(cx - 7, cy - h / 2, barW, h, 1, 1);
                Polygon triangle = new Polygon();
                triangle.addPoint(cx + 7, cy - h / 2);
                triangle.addPoint(cx - 3, cy);
                triangle.addPoint(cx + 7, cy + h / 2);
                g2.fillPolygon(triangle);
            }

            g2.dispose();
        }
    }

    // Shuffle & Repeat Buttons with Active Spotify Green Dots
    static class ModeButton extends JButton {
        private boolean active = false;
        private final String label;
        private boolean hovering = false;

        public ModeButton(String label, String tooltip) {
            this.label = label;
            setToolTipText(tooltip);
            setPreferredSize(new Dimension(38, 38));
            setMinimumSize(new Dimension(38, 38));
            setMaximumSize(new Dimension(38, 38));
            setFocusPainted(false);
            setBorderPainted(false);
            setContentAreaFilled(false);
            setCursor(new Cursor(Cursor.HAND_CURSOR));

            addMouseListener(new MouseAdapter() {
                public void mouseEntered(MouseEvent e) {
                    hovering = true;
                    repaint();
                }

                public void mouseExited(MouseEvent e) {
                    hovering = false;
                    repaint();
                }
            });
        }

        public void setActive(boolean active) {
            this.active = active;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int cx = getWidth() / 2;
            int cy = getHeight() / 2;

            if (hovering) {
                g2.setColor(new Color(45, 45, 45));
                g2.fillOval(cx - 15, cy - 15, 30, 30);
            }

            // High contrast color
            g2.setColor(active ? new Color(29, 185, 84) : (hovering ? Color.WHITE : new Color(175, 175, 175)));
            g2.setFont(new Font("Segoe UI Symbol", Font.BOLD, 17));
            FontMetrics fm = g2.getFontMetrics();
            int tx = cx - fm.stringWidth(label) / 2;
            int ty = cy + fm.getAscent() / 2 - 2;
            g2.drawString(label, tx, ty);

            // Active green dot underneath
            if (active) {
                g2.setColor(new Color(29, 185, 84));
                g2.fillOval(cx - 2, getHeight() - 6, 4, 4);
            }

            g2.dispose();
        }
    }

    // ==================== SPOTIFY CUSTOM SLIDER UI ====================

    static class SpotifySliderUI extends BasicSliderUI {
        private final Color trackColor;
        private final Color progressColor;
        private boolean hovering = false;

        public SpotifySliderUI(JSlider b, Color trackColor, Color progressColor) {
            super(b);
            this.trackColor = trackColor;
            this.progressColor = progressColor;
            b.setOpaque(false);
            b.setCursor(new Cursor(Cursor.HAND_CURSOR));
            b.addMouseListener(new MouseAdapter() {
                public void mouseEntered(MouseEvent e) {
                    hovering = true;
                    b.repaint();
                }

                public void mouseExited(MouseEvent e) {
                    hovering = false;
                    b.repaint();
                }

                public void mousePressed(MouseEvent e) {
                    int pos = e.getX();
                    int val = valueForXPosition(pos);
                    b.setValue(val);
                }
            });
        }

        @Override
        protected Dimension getThumbSize() {
            return new Dimension(12, 12);
        }

        @Override
        public void paintTrack(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Rectangle t = trackRect;
            int trackHeight = 4;
            int y = t.y + (t.height - trackHeight) / 2;

            g2.setColor(trackColor);
            g2.fillRoundRect(t.x, y, t.width, trackHeight, 4, 4);

            int fillWidth = thumbRect.x + thumbRect.width / 2 - t.x;
            if (fillWidth > 0) {
                g2.setColor(hovering ? new Color(30, 215, 96) : progressColor);
                g2.fillRoundRect(t.x, y, Math.min(fillWidth, t.width), trackHeight, 4, 4);
            }
            g2.dispose();
        }

        @Override
        public void paintThumb(Graphics g) {
            if (hovering || slider.getValueIsAdjusting()) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(Color.WHITE);
                int y = thumbRect.y + (thumbRect.height - 12) / 2;
                g2.fillOval(thumbRect.x, y, 12, 12);
                g2.dispose();
            }
        }
    }

    // ==================== MAIN APPLICATION CONSTRUCTOR ====================

    public MusicApp() throws SQLException {
        super("MelodyDesk — Spotify Player & Playlist Manager");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setSize(1180, 720);
        setMinimumSize(new Dimension(960, 600));
        setLocationRelativeTo(null);
        getContentPane().setBackground(bgMain);
        setLayout(new BorderLayout(0, 0));

        ensureSchemaUpdates();

        // 1. TOP HEADER (Search & Title)
        JPanel top = new JPanel(new BorderLayout(16, 0));
        top.setBackground(bgSidebar);
        top.setBorder(new EmptyBorder(14, 20, 14, 20));

        JLabel logo = new JLabel("♫  MELODYDESK");
        logo.setForeground(spotifyGreen);
        logo.setFont(new Font("Segoe UI", Font.BOLD, 22));
        top.add(logo, BorderLayout.WEST);

        JPanel searchBar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        searchBar.setBackground(bgSidebar);

        search.setBackground(cardBg);
        search.setForeground(textPrimary);
        search.setCaretColor(spotifyGreen);
        search.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(60, 60, 60), 1),
                BorderFactory.createEmptyBorder(6, 12, 6, 12)
        ));
        search.setFont(new Font("Segoe UI", Font.PLAIN, 13));
        search.addActionListener(e -> runSQL(this::loadSongs));

        JButton searchBtn = button("Search", () -> runSQL(this::loadSongs));
        searchBar.add(new JLabel("Search Library: ") {{
            setForeground(textMuted);
            setFont(new Font("Segoe UI", Font.PLAIN, 12));
        }});
        searchBar.add(search);
        searchBar.add(searchBtn);
        top.add(searchBar, BorderLayout.EAST);
        add(top, BorderLayout.NORTH);

        // 2. SIDEBAR
        JPanel sidebar = new JPanel();
        sidebar.setBackground(bgSidebar);
        sidebar.setBorder(new EmptyBorder(20, 16, 20, 16));
        sidebar.setLayout(new BoxLayout(sidebar, BoxLayout.Y_AXIS));
        sidebar.setPreferredSize(new Dimension(230, 0));

        JLabel navTitle = new JLabel("YOUR LIBRARY");
        navTitle.setForeground(textMuted);
        navTitle.setFont(new Font("Segoe UI", Font.BOLD, 11));
        sidebar.add(navTitle);
        sidebar.add(Box.createVerticalStrut(14));

        JButton allSongsBtn = button("All Songs", () -> runSQL(() -> {
            showingLibrary = true;
            loadSongs();
        }));
        allSongsBtn.setMaximumSize(new Dimension(200, 36));
        sidebar.add(allSongsBtn);
        sidebar.add(Box.createVerticalStrut(16));

        JLabel playlistTitle = new JLabel("PLAYLISTS");
        playlistTitle.setForeground(textMuted);
        playlistTitle.setFont(new Font("Segoe UI", Font.BOLD, 11));
        sidebar.add(playlistTitle);
        sidebar.add(Box.createVerticalStrut(10));

        playlistBox.setMaximumSize(new Dimension(200, 34));
        playlistBox.setBackground(cardBg);
        playlistBox.setForeground(textPrimary);
        sidebar.add(playlistBox);
        sidebar.add(Box.createVerticalStrut(10));

        JButton openPlaylistBtn = button("Open Playlist", () -> runSQL(() -> {
            showingLibrary = false;
            loadSongs();
        }));
        openPlaylistBtn.setMaximumSize(new Dimension(200, 34));
        sidebar.add(openPlaylistBtn);
        sidebar.add(Box.createVerticalStrut(10));

        JButton newPlaylistBtn = button("+ New Playlist", () -> runSQL(this::newPlaylist));
        newPlaylistBtn.setMaximumSize(new Dimension(200, 34));
        sidebar.add(newPlaylistBtn);
        sidebar.add(Box.createVerticalStrut(10));

        JButton recentBtn = button("Recently Played", () -> runSQL(this::recent));
        recentBtn.setMaximumSize(new Dimension(200, 34));
        sidebar.add(recentBtn);

        sidebar.add(Box.createVerticalGlue());

        JButton addSongBtn = button("+ Add Song", () -> runSQL(this::addLibrarySong));
        addSongBtn.setMaximumSize(new Dimension(200, 32));
        sidebar.add(addSongBtn);
        sidebar.add(Box.createVerticalStrut(8));

        JButton delSongBtn = button("Delete Song", () -> runSQL(this::deleteLibrarySong));
        delSongBtn.setMaximumSize(new Dimension(200, 32));
        sidebar.add(delSongBtn);
        sidebar.add(Box.createVerticalStrut(16));

        JLabel branding = new JLabel("Spotify Bar • Java 26");
        branding.setForeground(new Color(80, 80, 80));
        branding.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        sidebar.add(branding);
        add(sidebar, BorderLayout.WEST);

        // 3. CENTER CONTENT
        table.setRowHeight(38);
        table.setBackground(bgMain);
        table.setForeground(textPrimary);
        table.setSelectionBackground(new Color(40, 40, 40));
        table.setSelectionForeground(spotifyGreen);
        table.setGridColor(new Color(30, 30, 30));
        table.setShowVerticalLines(false);
        table.setFont(new Font("Segoe UI", Font.PLAIN, 13));
        table.getTableHeader().setBackground(bgMain);
        table.getTableHeader().setForeground(textMuted);
        table.getTableHeader().setFont(new Font("Segoe UI", Font.BOLD, 12));
        table.getTableHeader().setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(45, 45, 45)));

        table.getColumnModel().getColumn(0).setMaxWidth(40);
        table.getColumnModel().getColumn(4).setMaxWidth(80);
        table.getColumnModel().getColumn(5).setMaxWidth(130);

        DefaultTableCellRenderer centerRenderer = new DefaultTableCellRenderer();
        centerRenderer.setHorizontalAlignment(JLabel.CENTER);
        table.getColumnModel().getColumn(0).setCellRenderer(centerRenderer);
        table.getColumnModel().getColumn(4).setCellRenderer(centerRenderer);

        table.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    Song s = selected();
                    if (s != null) playSong(s, 0);
                }
            }
        });

        JScrollPane scroll = new JScrollPane(table);
        scroll.getViewport().setBackground(bgMain);
        scroll.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
        add(scroll, BorderLayout.CENTER);

        // ==================== 4. SPOTIFY-STYLE BOTTOM PLAYER BAR ====================
        JPanel playerBar = new JPanel(new BorderLayout(16, 0));
        playerBar.setBackground(bgPlayer);
        playerBar.setPreferredSize(new Dimension(0, 96));
        playerBar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, new Color(40, 40, 40)),
                new EmptyBorder(10, 20, 10, 20)
        ));

        // --- LEFT SECTION: Currently Playing Song Info & Artwork ---
        JPanel leftPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 4));
        leftPanel.setBackground(bgPlayer);
        leftPanel.setPreferredSize(new Dimension(280, 75));

        artworkBox.setPreferredSize(new Dimension(56, 56));
        artworkBox.setBackground(cardBg);
        artworkBox.setBorder(BorderFactory.createLineBorder(new Color(50, 50, 50), 1));
        artworkBox.setLayout(new GridBagLayout());
        JLabel artIcon = new JLabel("♫");
        artIcon.setFont(new Font("Segoe UI", Font.PLAIN, 24));
        artIcon.setForeground(spotifyGreen);
        artworkBox.add(artIcon);
        leftPanel.add(artworkBox);

        JPanel trackInfo = new JPanel();
        trackInfo.setLayout(new BoxLayout(trackInfo, BoxLayout.Y_AXIS));
        trackInfo.setBackground(bgPlayer);
        trackInfo.setPreferredSize(new Dimension(170, 52));

        trackTitleLabel.setForeground(textPrimary);
        trackTitleLabel.setFont(new Font("Segoe UI", Font.BOLD, 13));
        trackArtistLabel.setForeground(textMuted);
        trackArtistLabel.setFont(new Font("Segoe UI", Font.PLAIN, 11));

        trackInfo.add(Box.createVerticalStrut(4));
        trackInfo.add(trackTitleLabel);
        trackInfo.add(Box.createVerticalStrut(4));
        trackInfo.add(trackArtistLabel);
        leftPanel.add(trackInfo);

        likeBtn.setBackground(bgPlayer);
        likeBtn.setForeground(textMuted);
        likeBtn.setFont(new Font("Segoe UI", Font.BOLD, 18));
        likeBtn.setBorder(BorderFactory.createEmptyBorder());
        likeBtn.setFocusPainted(false);
        likeBtn.setContentAreaFilled(false);
        likeBtn.setCursor(new Cursor(Cursor.HAND_CURSOR));
        likeBtn.addActionListener(e -> {
            if (activeSong != null) {
                boolean fav = likeBtn.getText().equals("♥");
                likeBtn.setText(fav ? "♡" : "♥");
                likeBtn.setForeground(fav ? textMuted : spotifyGreen);
                status.setText((fav ? "Removed from" : "Added to") + " Favorites: " + activeSong.title());
            }
        });
        leftPanel.add(likeBtn);
        playerBar.add(leftPanel, BorderLayout.WEST);

        // --- CENTER SECTION: Controls & Timeline (Crisp Clear Vector Buttons) ---
        JPanel centerPanel = new JPanel();
        centerPanel.setLayout(new BoxLayout(centerPanel, BoxLayout.Y_AXIS));
        centerPanel.setBackground(bgPlayer);

        // Top Row: Playback Control Buttons (Shuffle, Prev, Play/Pause, Next, Repeat)
        JPanel controlsRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 18, 0));
        controlsRow.setBackground(bgPlayer);

        // Shuffle button
        shuffleBtn.addActionListener(e -> {
            shuffle = !shuffle;
            shuffleBtn.setActive(shuffle);
            status.setText("Shuffle " + (shuffle ? "ON" : "OFF"));
        });
        controlsRow.add(shuffleBtn);

        // Previous button (Crisp vector graphics |◀)
        prevBtn.addActionListener(e -> navigate(-1));
        controlsRow.add(prevBtn);

        // Large Play/Pause Button (Crisp solid circle + vector Play ▶ / Pause ❚❚)
        playPauseBtn.addActionListener(e -> togglePlayPause());
        controlsRow.add(playPauseBtn);

        // Next button (Crisp vector graphics ▶| )
        nextBtn.addActionListener(e -> navigate(1));
        controlsRow.add(nextBtn);

        // Repeat button
        repeatBtn.addActionListener(e -> {
            repeat = !repeat;
            repeatBtn.setActive(repeat);
            status.setText("Repeat " + (repeat ? "ON" : "OFF"));
        });
        controlsRow.add(repeatBtn);

        centerPanel.add(controlsRow);
        centerPanel.add(Box.createVerticalStrut(6));

        // Bottom Row: Timeline (Elapsed Time, Seek Slider, Remaining/Duration Time)
        JPanel timelineRow = new JPanel(new BorderLayout(10, 0));
        timelineRow.setBackground(bgPlayer);
        timelineRow.setMaximumSize(new Dimension(560, 24));

        timeElapsedLabel.setForeground(textMuted);
        timeElapsedLabel.setFont(new Font("Segoe UI", Font.BOLD, 11));
        timeElapsedLabel.setPreferredSize(new Dimension(40, 20));
        timeElapsedLabel.setHorizontalAlignment(JLabel.RIGHT);
        timelineRow.add(timeElapsedLabel, BorderLayout.WEST);

        progressSlider.setUI(new SpotifySliderUI(progressSlider, sliderTrack, spotifyGreen));
        progressSlider.addChangeListener(e -> {
            if (progressSlider.getValueIsAdjusting()) {
                currentElapsedSeconds = progressSlider.getValue();
                updateDurationLabels();
            }
        });
        progressSlider.addMouseListener(new MouseAdapter() {
            public void mouseReleased(MouseEvent e) {
                if (activeSong != null) {
                    int targetSec = progressSlider.getValue();
                    playSong(activeSong, targetSec);
                }
            }
        });
        timelineRow.add(progressSlider, BorderLayout.CENTER);

        timeDurationLabel.setForeground(textMuted);
        timeDurationLabel.setFont(new Font("Segoe UI", Font.BOLD, 11));
        timeDurationLabel.setPreferredSize(new Dimension(46, 20));
        timeDurationLabel.setCursor(new Cursor(Cursor.HAND_CURSOR));
        timeDurationLabel.setToolTipText("Click to toggle between remaining time and total duration");
        timeDurationLabel.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) {
                showTimeRemaining = !showTimeRemaining;
                updateDurationLabels();
            }
        });
        timelineRow.add(timeDurationLabel, BorderLayout.EAST);

        centerPanel.add(timelineRow);
        playerBar.add(centerPanel, BorderLayout.CENTER);

        // --- RIGHT SECTION: Volume & Link Audio ---
        JPanel rightPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 16));
        rightPanel.setBackground(bgPlayer);
        rightPanel.setPreferredSize(new Dimension(280, 75));

        JButton linkAudioBtn = button("📁 Link MP3", this::linkLocalAudioFile);
        linkAudioBtn.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        linkAudioBtn.setToolTipText("Link any local .mp3 audio file to hear full audio");
        rightPanel.add(linkAudioBtn);

        JLabel volIcon = new JLabel("🔊");
        volIcon.setForeground(textMuted);
        volIcon.setFont(new Font("Segoe UI", Font.PLAIN, 14));
        rightPanel.add(volIcon);

        volumeSlider.setPreferredSize(new Dimension(90, 18));
        volumeSlider.setUI(new SpotifySliderUI(volumeSlider, sliderTrack, textPrimary));
        volumeSlider.addChangeListener(e -> {
            int vol = volumeSlider.getValue();
            if (vol == 0) {
                currentGain = -80.0f;
                volIcon.setText("🔇");
            } else {
                currentGain = (float) (20.0 * Math.log10(vol / 100.0));
                volIcon.setText(vol > 50 ? "🔊" : "🔉");
            }
        });
        rightPanel.add(volumeSlider);

        playerBar.add(rightPanel, BorderLayout.EAST);

        // 5. STATUS BAR (Very Bottom)
        JPanel statusContainer = new JPanel(new BorderLayout());
        statusContainer.setBackground(bgPlayer);
        statusContainer.add(playerBar, BorderLayout.CENTER);

        JPanel bottomStatus = new JPanel(new BorderLayout());
        bottomStatus.setBackground(new Color(15, 15, 15));
        bottomStatus.setBorder(new EmptyBorder(3, 16, 3, 16));
        status.setForeground(new Color(120, 120, 120));
        status.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        bottomStatus.add(status, BorderLayout.WEST);

        JPanel quickActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        quickActions.setBackground(new Color(15, 15, 15));

        JButton toPlaylistBtn = button("+ To Playlist", () -> runSQL(() -> modifyMembership(true)));
        toPlaylistBtn.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        JButton fromPlaylistBtn = button("− From Playlist", () -> runSQL(() -> modifyMembership(false)));
        fromPlaylistBtn.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        JButton sortBtn = button("Sort", this::sort);
        sortBtn.setFont(new Font("Segoe UI", Font.PLAIN, 11));

        quickActions.add(toPlaylistBtn);
        quickActions.add(fromPlaylistBtn);
        quickActions.add(sortBtn);
        bottomStatus.add(quickActions, BorderLayout.EAST);

        statusContainer.add(bottomStatus, BorderLayout.SOUTH);
        add(statusContainer, BorderLayout.SOUTH);

        // 6. REAL-TIME PROGRESS TIMER (Updates slider & duration every 250ms)
        progressTimer = new javax.swing.Timer(250, new ActionListener() {
            private int subSecondCounter = 0;

            @Override
            public void actionPerformed(ActionEvent e) {
                if (isPlaying && !isPaused && activeSong != null) {
                    subSecondCounter++;
                    if (subSecondCounter >= 4) { // Every 1 second
                        subSecondCounter = 0;
                        currentElapsedSeconds++;
                        if (!progressSlider.getValueIsAdjusting()) {
                            progressSlider.setValue(currentElapsedSeconds);
                        }
                        updateDurationLabels();

                        if (currentElapsedSeconds >= activeSong.seconds()) {
                            if (repeat) {
                                playSong(activeSong, 0);
                            } else {
                                navigate(1);
                            }
                        }
                    }
                }
            }
        });

        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && selected() != null) {
                status.setText("Selected: " + selected());
            }
        });

        loadPlaylists();
        loadSongs();
        queue.addAll(visible);
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try {
                loadConfig();
                UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());

                if (!testConnection()) {
                    boolean ok = promptForPassword();
                    if (!ok || !testConnection()) {
                        JOptionPane.showMessageDialog(null,
                                "Access denied for MySQL user '" + user + "'.\n\n" +
                                "Please enter your MySQL root password in the file:\n" +
                                new File(CONFIG_FILE).getAbsolutePath() + "\n\n" +
                                "Example line in db.properties:\n" +
                                "db.password=your_actual_password",
                                "MySQL Password Required", JOptionPane.WARNING_MESSAGE);
                        return;
                    }
                }

                new MusicApp().setVisible(true);
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(null,
                        "Cannot start MelodyDesk. Please check MySQL setup and credentials.\n" + ex.getMessage(),
                        "Startup Error", JOptionPane.ERROR_MESSAGE);
            }
        });
    }
}
