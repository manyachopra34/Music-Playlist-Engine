# MelodyDesk — Java Swing + MySQL JDBC

## Requirements
- JDK 17+
- Maven 3.8+
- MySQL Server 8+

## Setup
1. Start MySQL server.
2. In MySQL Workbench, open `database/setup.sql` and execute the entire script. The script creates tables and loads 20 example song metadata records (title, artist, album, duration) and starter playlists. Running it again won't duplicate seeded songs.
3. Set database credentials using environment variables:
   - `MUSIC_DB_URL` (default: `jdbc:mysql://localhost:3306/music_playlist`)
   - `MUSIC_DB_USER` (default: `root`)
   - `MUSIC_DB_PASSWORD` (default: empty string)
4. Open a terminal in this folder and run: `mvn compile exec:java`

### Windows PowerShell example
```powershell
$env:MUSIC_DB_USER="root"
$env:MUSIC_DB_PASSWORD="your_mysql_password"
mvn compile exec:java
```

### What it does
- Shows 20 preloaded example songs from MySQL on startup.
- Create playlists; add and remove songs from playlists.
- Search songs by title/artist; sort displayed songs by title, artist, album, or duration.
- Play (simulation), next, previous, shuffle mode, persistent recently played history.
- Add/delete songs in the master music library.
- Uses JDBC `PreparedStatement`, `ResultSet`, try-with-resources, SQL joins and foreign keys.

### Limitations
- Playback is simulated; this project does not contain or play copyrighted MP3 audio.
- Shuffle affects navigation to next song; it does not rewrite the database playlist order.
- Search and sort change the current table view; playlist membership persists in MySQL.
- Requires a running MySQL server and MySQL JDBC driver (downloaded by Maven on first run).
