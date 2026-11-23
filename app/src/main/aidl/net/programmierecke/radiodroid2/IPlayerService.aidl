package net.programmierecke.radiodroid2;

import net.programmierecke.radiodroid2.service.PauseReason;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.live.StreamLiveInfo;
import net.programmierecke.radiodroid2.station.live.ShoutcastInfo;
import net.programmierecke.radiodroid2.players.PlayState;
import net.programmierecke.radiodroid2.players.selector.PlayerType;
import android.support.v4.media.session.MediaSessionCompat;

interface IPlayerService
{
void SetStation(in DataRadioStation station);
void SetAlarmFade(int startVolume, int targetVolume, int durationMs);
void Play(boolean isAlarm);
void Pause(in PauseReason pauseReason);
void Resume();
void Stop();
void SkipToNext();
void SkipToPrevious();
void addTimer(int secondsAdd);
void clearTimer();
long getTimerSeconds();
String getCurrentStationID();
DataRadioStation getCurrentStation();
StreamLiveInfo getMetadataLive();
ShoutcastInfo getShoutcastInfo();
MediaSessionCompat.Token getMediaSessionToken();
boolean isPlaying();
PlayState getPlayerState();
void startRecording();
void stopRecording();
boolean isRecording();
String getCurrentRecordFileName();
long getTransferredBytes();
long getBufferedSeconds();
long getLastPlayStartTime();
long getTotalPlayTime();
long getStationListenExtraMillis();
boolean getIsHls();
PauseReason getPauseReason();
boolean isNotificationActive();
int getAudioSessionId();

// 响度均衡的「本台微调」（dB）。只活在播放服务进程内，不落盘。
float getLoudnessTrimDb();
void setLoudnessTrimDb(float db);

void enableMPD(String hostname, int port);
void disableMPD();
}
