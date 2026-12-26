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
int getAdaptiveQuality();
int getAdaptiveReason();
boolean isAdaptivePulseActive();
int getAdaptiveCushionProgressMs();
int getAdaptiveCushionTargetMs();
void seekToLiveEdge();
long getLastPlayStartTime();
long getTotalPlayTime();
long getStationListenExtraMillis(String stationUuid);
boolean getIsHls();
PauseReason getPauseReason();
boolean isNotificationActive();
int getAudioSessionId();

void enableMPD(String hostname, int port);
void disableMPD();

// DLNA 远程输出（投放）模式：本地播放器停止，通知与 MediaSession 由 DlnaManager 驱动
void EnterDlnaPlayback(in DataRadioStation station, String deviceName);
void UpdateDlnaPlaybackState(boolean playing);
void UpdateDlnaLiveInfo(in StreamLiveInfo liveInfo);
void ExitDlnaPlayback();
boolean isRemoteDlnaPlayback();
String getRemoteDeviceName();
}
