CREATE DATABASE IF NOT EXISTS music_playlist CHARACTER SET utf8mb4;
USE music_playlist;
CREATE TABLE IF NOT EXISTS songs (
  id INT AUTO_INCREMENT PRIMARY KEY,
  title VARCHAR(160) NOT NULL,
  artist VARCHAR(160) NOT NULL,
  album VARCHAR(160) NOT NULL,
  duration INT NOT NULL,
  audio_path VARCHAR(500) NULL,
  is_favorite TINYINT NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS playlists (id INT AUTO_INCREMENT PRIMARY KEY,name VARCHAR(100) NOT NULL UNIQUE);
CREATE TABLE IF NOT EXISTS playlist_songs (playlist_id INT NOT NULL,song_id INT NOT NULL,position INT NOT NULL DEFAULT 0,PRIMARY KEY(playlist_id,song_id),FOREIGN KEY(playlist_id) REFERENCES playlists(id) ON DELETE CASCADE,FOREIGN KEY(song_id) REFERENCES songs(id) ON DELETE CASCADE);
CREATE TABLE IF NOT EXISTS play_history (id BIGINT AUTO_INCREMENT PRIMARY KEY,song_id INT NOT NULL,played_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,FOREIGN KEY(song_id) REFERENCES songs(id) ON DELETE CASCADE);
INSERT IGNORE INTO playlists(id,name) VALUES(1,'Favorites'),(2,'Chill Vibes'),(3,'Workout');
INSERT INTO songs(title,artist,album,duration) SELECT seed.title,seed.artist,seed.album,seed.duration FROM (
 SELECT 'Blinding Lights' title,'The Weeknd' artist,'After Hours' album,200 duration UNION ALL
 SELECT 'Shape of You','Ed Sheeran','Divide',234 UNION ALL
 SELECT 'Levitating','Dua Lipa','Future Nostalgia',203 UNION ALL
 SELECT 'Perfect','Ed Sheeran','Divide',263 UNION ALL
 SELECT 'Believer','Imagine Dragons','Evolve',204 UNION ALL
 SELECT 'Starboy','The Weeknd','Starboy',230 UNION ALL
 SELECT 'As It Was','Harry Styles','Harry''s House',167 UNION ALL
 SELECT 'Heat Waves','Glass Animals','Dreamland',239 UNION ALL
 SELECT 'Kesariya','Arijit Singh','Brahmastra',268 UNION ALL
 SELECT 'Tum Hi Ho','Arijit Singh','Aashiqui 2',262 UNION ALL
 SELECT 'Chaleya','Arijit Singh','Jawan',200 UNION ALL
 SELECT 'Apna Bana Le','Arijit Singh','Bhediya',261 UNION ALL
 SELECT 'Heeriye','Jasleen Royal','Heeriye',194 UNION ALL
 SELECT 'Excuses','AP Dhillon','Hidden Gems',176 UNION ALL
 SELECT 'Brown Munde','AP Dhillon','Brown Munde',255 UNION ALL
 SELECT 'Lover','Diljit Dosanjh','MoonChild Era',190 UNION ALL
 SELECT 'Hass Hass','Diljit Dosanjh','Hass Hass',160 UNION ALL
 SELECT 'Night Changes','One Direction','Four',226 UNION ALL
 SELECT 'Senorita','Shawn Mendes','Senorita',191 UNION ALL
 SELECT 'Counting Stars','OneRepublic','Native',257 UNION ALL
 SELECT 'Raataan Lambiyan','Jubin Nautiyal','Shershaah',230 UNION ALL
 SELECT 'Ghungroo','Arijit Singh','War',302 UNION ALL
 SELECT 'Tera Ban Jaunga','Akhil Sachdeva','Kabir Singh',236 UNION ALL
 SELECT 'Pasoori Nu','Arijit Singh','Satyaprem Ki Katha',230 UNION ALL
 SELECT 'Illuminati','Sushin Shyam','Aavesham',193 UNION ALL
 SELECT 'Ve Kamleya','Arijit Singh','Rocky Aur Rani Kii Prem Kahaani',247 UNION ALL
 SELECT 'Pehle Bhi Main','Vishal Mishra','Animal',250 UNION ALL
 SELECT 'Softly','Karan Aujla','Making Memories',155 UNION ALL
 SELECT 'Winning Speech','Karan Aujla','Four Me',213 UNION ALL
 SELECT 'Admiring You','Karan Aujla','Making Memories',214 UNION ALL
 SELECT 'GOAT','Diljit Dosanjh','G.O.A.T.',223 UNION ALL
 SELECT 'Lemonade','Diljit Dosanjh','Drive Thru',174 UNION ALL
 SELECT 'Insane','AP Dhillon','Insane',206 UNION ALL
 SELECT 'With You','AP Dhillon','With You',154 UNION ALL
 SELECT 'Save Your Tears','The Weeknd','After Hours',215 UNION ALL
 SELECT 'Stay','The Kid LAROI','F*CK LOVE 3',141 UNION ALL
 SELECT 'Watermelon Sugar','Harry Styles','Fine Line',174 UNION ALL
 SELECT 'Bad Guy','Billie Eilish','When We All Fall Asleep',194 UNION ALL
 SELECT 'Flowers','Miley Cyrus','Endless Summer Vacation',200 UNION ALL
 SELECT 'Viva La Vida','Coldplay','Viva La Vida',242
) seed WHERE NOT EXISTS(SELECT 1 FROM songs s WHERE s.title=seed.title AND s.artist=seed.artist);
INSERT IGNORE INTO playlist_songs(playlist_id,song_id,position) SELECT 1,id,id FROM songs WHERE artist IN ('Arijit Singh','The Weeknd','Diljit Dosanjh');
INSERT IGNORE INTO playlist_songs(playlist_id,song_id,position) SELECT 2,id,id FROM songs WHERE artist IN ('Ed Sheeran','Jasleen Royal','Harry Styles','Jubin Nautiyal','Coldplay');
INSERT IGNORE INTO playlist_songs(playlist_id,song_id,position) SELECT 3,id,id FROM songs WHERE artist IN ('Imagine Dragons','Dua Lipa','OneRepublic','AP Dhillon','Karan Aujla');
