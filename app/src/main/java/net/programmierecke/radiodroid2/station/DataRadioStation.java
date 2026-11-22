package net.programmierecke.radiodroid2.station;

import java.util.ArrayList;
import java.util.List;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.room.ColumnInfo;
import androidx.room.Entity;
import androidx.room.Ignore;
import androidx.room.Index;
import androidx.room.PrimaryKey;
import android.os.Parcel;
import android.os.Parcelable;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.text.TextUtils;
import android.util.Log;

import com.squareup.picasso.Picasso;
import com.squareup.picasso.Target;

import net.programmierecke.radiodroid2.ActivityMain;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.StationSaveManager;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.service.MediaSessionCallback;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;


import okhttp3.OkHttpClient;

import static net.programmierecke.radiodroid2.Utils.resourceToUri;

@Entity(tableName = "radio_stations",
		indices = {
				@Index(value = {"name"}),
				@Index(value = {"clickcount"}),
				@Index(value = {"votes"}),
				@Index(value = {"lastchangetime"}),
				@Index(value = {"lastclicktime"}),
				@Index(value = {"country"}),
				@Index(value = {"countrycode"}),
				@Index(value = {"language"}),
				@Index(value = {"tags"})
		})
public class DataRadioStation implements Parcelable {
	static final String TAG = "DATAStation";
	public static final int MAX_REFRESH_RETRIES = 16;

	public static final String RADIO_STATION_LOCAL_INFO_CHAGED = "net.programmierecke.radiodroid2.radiostation.changed";
	public static final String RADIO_STATION_UUID = "UUID";

    public DataRadioStation() {
	}

	// 以下字段与 radio_stations 表列一一对应，字段顺序保持与旧实体一致，
	// 以保证 Room 生成的建表语句不变（数据库文件/版本/导出格式保持兼容）。
	@PrimaryKey
	@NonNull
	@ColumnInfo(name = "station_uuid")
	public String StationUuid="";

	@ColumnInfo(name = "change_uuid")
	public String ChangeUuid="";

	@ColumnInfo(name = "name")
	public String Name;

	@ColumnInfo(name = "url")
	public String StreamUrl;

	@ColumnInfo(name = "homepage")
	public String HomePageUrl;

	@ColumnInfo(name = "favicon")
	public String IconUrl;

	@ColumnInfo(name = "country")
	public String Country;

	@ColumnInfo(name = "countrycode")
	public String CountryCode;

	@ColumnInfo(name = "state")
	public String State;

	@ColumnInfo(name = "tags")
	public String TagsAll;

	@ColumnInfo(name = "language")
	public String Language;

	@ColumnInfo(name = "clickcount")
	public int ClickCount;

	@ColumnInfo(name = "clicktrend")
	public int ClickTrend;

	@ColumnInfo(name = "votes")
	public int Votes;

	@ColumnInfo(name = "bitrate")
	public int Bitrate;

	@ColumnInfo(name = "codec")
	public String Codec;

	@ColumnInfo(name = "lastcheckok")
	public boolean Working = true;

	@ColumnInfo(name = "hls")
	public boolean Hls = false;

	@ColumnInfo(name = "lastchangetime")
	public String LastChangeTime;

	@ColumnInfo(name = "lastclicktime")
	public String LastClickTime;

	// 以下为运行时字段，不参与持久化
	@Ignore
	public int RefreshRetryCount;

	@Ignore
	public boolean DeletedOnServer = false;

	@Ignore
	public String playableUrl;

	@Ignore
	public StationSaveManager queue;

	@Ignore
	@Deprecated
	public String StationId = "";

	public String getShortDetails(Context ctx) {
		List<String> aList = new ArrayList<String>();
		if (DeletedOnServer){
			aList.add(ctx.getResources().getString(R.string.station_detail_deleted_on_server));
		}
		if (!Working){
			aList.add(ctx.getResources().getString(R.string.station_detail_broken));
		}
		if (Bitrate > 0){
			aList.add(ctx.getResources().getString(R.string.station_detail_bitrate, Bitrate));
		}
		if (State != null) {
			if (!State.trim().equals(""))
				aList.add(State);
		}
		if (Language != null) {
			if (!Language.trim().equals(""))
				aList.add(Language);
		}
		return TextUtils.join(", ", aList);
	}

	public String getLongDetails(Context ctx) {
		List<String> aList = new ArrayList<>();
		if (DeletedOnServer){
			aList.add(ctx.getResources().getString(R.string.station_detail_deleted_on_server));
		}
		if (!Working){
			aList.add(ctx.getResources().getString(R.string.station_detail_broken));
		}
		if (Bitrate > 0){
			aList.add(ctx.getResources().getString(R.string.station_detail_bitrate, Bitrate));
		}
		if(!TextUtils.isEmpty(Codec)) {
			aList.add(Codec);
		}
		if (State != null) {
			if (!State.trim().equals(""))
				aList.add(State);
		}
		if (Language != null) {
			if (!Language.trim().equals(""))
				aList.add(Language);
		}
		return TextUtils.join(", ", aList);
	}

	public boolean hasIcon() {
		return !TextUtils.isEmpty(IconUrl);
	}

	private void fixStationFields() {
		if (Name == null || TextUtils.isEmpty(Name.trim())) {
			Name = "Unknown Station";
		}
		if (StationUuid == null) {
			StationUuid = "";
		}
		if (StreamUrl == null) {
			StreamUrl = "";
		}
		if (TagsAll == null) {
			TagsAll = "";
		}
		if (IconUrl == null || TextUtils.isEmpty(IconUrl.trim())) {
			IconUrl = "";
		}
	}

	public static List<DataRadioStation> DecodeJson(String result) {
		List<DataRadioStation> aList = new ArrayList<DataRadioStation>();
		if (result != null) {
			if (TextUtils.isGraphic(result)) {
				try {
					JSONArray jsonArray = new JSONArray(result);
					for (int i = 0; i < jsonArray.length(); i++) {
						try {
							JSONObject anObject = jsonArray.getJSONObject(i);

							DataRadioStation aStation = new DataRadioStation();
							// 检查是否有name字段
							if (anObject.has("name")) {
								aStation.Name = anObject.optString("name", "Unknown Station");
						} else {
							aStation.Name = "Unknown Station";
						}
							aStation.StreamUrl = "";
							if (anObject.has("url")) {
								aStation.StreamUrl = anObject.getString("url");
							}
							if (anObject.has("stationuuid")) {
								aStation.StationUuid = anObject.getString("stationuuid");
							}
							if (!aStation.hasValidUuid()) {
								if (anObject.has("id")) {
									aStation.StationId = anObject.getString("id");
								}
							}
							if (anObject.has("changeuuid")) {
								aStation.ChangeUuid = anObject.getString("changeuuid");
							}
							if (anObject.has("votes")) {
								aStation.Votes = anObject.getInt("votes");
							}
							if (anObject.has("refreshretrycount")) {
								aStation.RefreshRetryCount = anObject.getInt("refreshretrycount");
							} else {
								aStation.RefreshRetryCount = 0;
							}
							if (anObject.has("homepage")) {
								aStation.HomePageUrl = anObject.getString("homepage");
							}
							if (anObject.has("tags")) {
								aStation.TagsAll = anObject.getString("tags");
							}
							if (anObject.has("country")) {
								aStation.Country = anObject.getString("country");
							}
							if (anObject.has("countrycode")) {
								aStation.CountryCode = anObject.getString("countrycode");
							}
							if (anObject.has("state")) {
								aStation.State = anObject.getString("state");
							}
							if (anObject.has("favicon")) {
								aStation.IconUrl = anObject.getString("favicon");
							}
							if (anObject.has("language")) {
								aStation.Language = anObject.getString("language");
							}
							if (anObject.has("lastchangetime")) {
								aStation.LastChangeTime = anObject.getString("lastchangetime");
							}
							if (anObject.has("clickcount")) {
								aStation.ClickCount = anObject.getInt("clickcount");
							}
							if (anObject.has("clicktrend")) {
								aStation.ClickTrend = anObject.getInt("clicktrend");
							}
							if (anObject.has("bitrate")) {
								aStation.Bitrate = anObject.getInt("bitrate");
							}
							if (anObject.has("codec")) {
								aStation.Codec = anObject.getString("codec");
							}
							if (anObject.has("lastcheckok")){
								aStation.Working = anObject.getInt("lastcheckok") != 0;
							}
							if (anObject.has("hls")){
								aStation.Hls = anObject.getInt("hls") != 0;
							}
							if (anObject.has("DeletedOnServer")){
								aStation.DeletedOnServer = anObject.getInt("DeletedOnServer") != 0;
							}

							aStation.fixStationFields();

							aList.add(aStation);
						}catch(Exception e){
							Log.e(TAG, "DecodeJson() #2 "+e);
						}
					}

				} catch (JSONException e) {
					Log.e(TAG, "DecodeJson() #1 "+e);
				}
			}
		}
		return aList;
	}

	public static DataRadioStation DecodeJsonSingle(String result) {
		if (result != null) {
			if (TextUtils.isGraphic(result)) {
				try {
					JSONObject anObject = new JSONObject(result);

					DataRadioStation aStation = new DataRadioStation();
					aStation.Name = anObject.getString("name");
					aStation.StreamUrl = "";
					if (anObject.has("url")) {
						aStation.StreamUrl = anObject.getString("url");
					}
					if (anObject.has("stationuuid")) {
						aStation.StationUuid = anObject.getString("stationuuid");
					}
					if (!aStation.hasValidUuid()) {
						aStation.StationId = anObject.getString("id");
					}
					if (anObject.has("changeuuid")) {
						aStation.ChangeUuid = anObject.getString("changeuuid");
					}
					aStation.Votes = anObject.getInt("votes");
					if (anObject.has("refreshretrycount")) {
						aStation.RefreshRetryCount = anObject.getInt("refreshretrycount");
					} else {
						aStation.RefreshRetryCount = 0;
					}
					aStation.HomePageUrl = anObject.getString("homepage");
					aStation.TagsAll = anObject.getString("tags");
					aStation.Country = anObject.getString("country");
					if (anObject.has("countrycode")) {
						aStation.CountryCode = anObject.getString("countrycode");
					}
					aStation.State = anObject.getString("state");
					aStation.IconUrl = anObject.getString("favicon");
					aStation.Language = anObject.getString("language");
					if (anObject.has("lastchangetime")) {
						aStation.LastChangeTime = anObject.getString("lastchangetime");
					}
					aStation.ClickCount = anObject.getInt("clickcount");
					if (anObject.has("clicktrend")) {
						aStation.ClickTrend = anObject.getInt("clicktrend");
					}
					if (anObject.has(("bitrate"))) {
						aStation.Bitrate = anObject.getInt("bitrate");
					}
					if (anObject.has("codec")) {
						aStation.Codec = anObject.getString("codec");
					}
					if (anObject.has("lastcheckok")){
						aStation.Working = anObject.getInt("lastcheckok") != 0;
					}
					if (anObject.has("DeletedOnServer")){
						aStation.DeletedOnServer = anObject.getInt("DeletedOnServer") != 0;
					}

					aStation.fixStationFields();

					return aStation;
				} catch (JSONException e) {
					Log.e(TAG, "DecodeJsonSingle() "+e);
				}
			}
		}
		return null;
	}

	public JSONObject toJson(){
		JSONObject obj = new JSONObject();
		try {
			if (TextUtils.isEmpty(StationUuid)) {
				obj.put("id", StationId);
			} else {
				obj.put("stationuuid", StationUuid);
			}
			obj.put("changeuuid",ChangeUuid);
			obj.put("name",Name);
			obj.put("homepage",HomePageUrl);
			obj.put("url",StreamUrl);
			obj.put("favicon",IconUrl);
			obj.put("country",Country);
			obj.put("countrycode",CountryCode);
			obj.put("state",State);
			obj.put("tags",TagsAll);
			obj.put("language",Language);
			obj.put("clickcount",ClickCount);
			obj.put("clicktrend",ClickTrend);
			if (RefreshRetryCount > 0) {
				obj.put("refreshretrycount", RefreshRetryCount);
			}
			obj.put("votes",Votes);
			obj.put("bitrate",""+Bitrate);
			obj.put("codec",Codec);
			obj.put("lastcheckok",Working ? "1" : "0");
			obj.put("DeletedOnServer",DeletedOnServer ? "1" : "0");
			return obj;
		} catch (JSONException e) {
			Log.e(TAG, "toJson() "+e);
		}

		return null;
	}

	@SuppressWarnings("deprecation") // 无 UUID 旧电台按 StationId 回退查询，getStationById 仍是有效功能路径
	public boolean refresh(final OkHttpClient httpClient, final Context context) {
		boolean success = false;
		DataRadioStation refreshedStation = (!TextUtils.isEmpty(StationUuid) ? Utils.getStationByUuid(httpClient, context, StationUuid) : Utils.getStationById(httpClient, context, StationId));

		if (refreshedStation != null && refreshedStation.hasValidUuid()) {
			copyPropertiesFrom(refreshedStation);
			RefreshRetryCount = 0;
			success = true;
		} else if (Utils.hasAnyConnection(context)) {
			RefreshRetryCount++;
		}
		return success;
	}

	public boolean hasValidUuid() {
		return !TextUtils.isEmpty(StationUuid);
	}

	public void copyPropertiesFrom(DataRadioStation station) {
		StationUuid = station.StationUuid;
		StationId = station.StationId;
		ChangeUuid = station.ChangeUuid;
		Name = station.Name;
		HomePageUrl = station.HomePageUrl;
		StreamUrl = station.StreamUrl;
		IconUrl = station.IconUrl;
		Country = station.Country;
		CountryCode = station.CountryCode;
		State = station.State;
		TagsAll = station.TagsAll;
		Language = station.Language;
		ClickCount = station.ClickCount;
		ClickTrend = station.ClickTrend;
		Votes = station.Votes;
		RefreshRetryCount = station.RefreshRetryCount;
		Bitrate = station.Bitrate;
		Codec = station.Codec;
		Working = station.Working;
	}


	@Override
	public int describeContents() {
		return 0;
	}

	@Override
	public void writeToParcel(Parcel dest, int flags) {
		dest.writeString(this.Name);
		dest.writeString(this.StationUuid);
		dest.writeString(this.ChangeUuid);
		dest.writeString(this.StreamUrl);
		dest.writeString(this.HomePageUrl);
		dest.writeString(this.IconUrl);
		dest.writeString(this.Country);
		dest.writeString(this.CountryCode);
		dest.writeString(this.State);
		dest.writeString(this.TagsAll);
		dest.writeString(this.Language);
		dest.writeInt(this.ClickCount);
		dest.writeInt(this.ClickTrend);
		dest.writeInt(this.Votes);
		dest.writeInt(this.Bitrate);
		dest.writeString(this.Codec);
		dest.writeByte(this.Working ? (byte) 1 : (byte) 0);
		dest.writeByte(this.Hls ? (byte) 1 : (byte) 0);
		dest.writeString(this.playableUrl);
		dest.writeString(this.StationId);
	}

	protected DataRadioStation(Parcel in) {
		this.Name = in.readString();
		this.StationUuid = in.readString();
		this.ChangeUuid = in.readString();
		this.StreamUrl = in.readString();
		this.HomePageUrl = in.readString();
		this.IconUrl = in.readString();
		this.Country = in.readString();
		this.CountryCode = in.readString();
		this.State = in.readString();
		this.TagsAll = in.readString();
		this.Language = in.readString();
		this.ClickCount = in.readInt();
		this.ClickTrend = in.readInt();
		this.Votes = in.readInt();
		this.Bitrate = in.readInt();
		this.Codec = in.readString();
		this.Working = in.readByte() != 0;
		this.Hls = in.readByte() != 0;
		this.playableUrl = in.readString();
		this.StationId = in.readString();
	}

	public static final Parcelable.Creator<DataRadioStation> CREATOR = new Parcelable.Creator<DataRadioStation>() {
		@Override
		public DataRadioStation createFromParcel(Parcel source) {
			return new DataRadioStation(source);
		}

		@Override
		public DataRadioStation[] newArray(int size) {
			return new DataRadioStation[size];
		}
	};

	public interface ShortcutReadyListener {
		void onShortcutReadyListener(ShortcutInfo shortcutInfo);
	}

    public void prepareShortcut(Context ctx, ShortcutReadyListener cb) {
        Picasso.get()
                .load((!hasIcon() ? resourceToUri(ctx.getResources(), R.drawable.ic_launcher).toString() : IconUrl))
                .error(R.drawable.ic_launcher)
                .into(new RadioIconTarget(ctx, this, cb));
    }

    class RadioIconTarget implements Target {
        DataRadioStation station;
        Context ctx;
        ShortcutReadyListener cb;

        RadioIconTarget(Context ctx, DataRadioStation station, ShortcutReadyListener cb) {
            super();
            this.ctx = ctx;
            this.station = station;
            this.cb = cb;
        }

        @Override
        public void onBitmapLoaded(Bitmap bitmap, Picasso.LoadedFrom from) {
            if (Build.VERSION.SDK_INT >= 25) {
                Bitmap iconBitmap = bitmap;
                if (iconBitmap == null) {
                    iconBitmap = android.graphics.BitmapFactory.decodeResource(ctx.getResources(), R.mipmap.ic_launcher);
                }
                Intent playByUUIDintent = new Intent(MediaSessionCallback.ACTION_PLAY_STATION_BY_UUID, null, ctx, ActivityMain.class)
                        .putExtra(MediaSessionCallback.EXTRA_STATION_UUID, station.StationUuid);
                ShortcutInfo shortcut = new ShortcutInfo.Builder(ctx.getApplicationContext(), ctx.getPackageName() + "/" + station.StationUuid)
                        .setShortLabel(station.Name)
                        .setIcon(Icon.createWithBitmap(iconBitmap))
                        .setIntent(playByUUIDintent)
                        .build();
                cb.onShortcutReadyListener(shortcut);
            } else {
                cb.onShortcutReadyListener(null);
            }
        }

        @Override
        public void onBitmapFailed(Exception e, Drawable errorDrawable) {
            if (errorDrawable instanceof BitmapDrawable) {
                onBitmapLoaded(((BitmapDrawable) errorDrawable).getBitmap(), null);
            } else {
                onBitmapLoaded(null, null);
            }
        }

        @Override
        public void onPrepareLoad(Drawable placeHolderDrawable) {

        }
    }
}
