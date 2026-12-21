package net.programmierecke.radiodroid2.station;

import java.util.ArrayList;
import java.util.List;
import java.io.IOException;
import java.io.StringReader;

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
import android.util.JsonReader;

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
		return DecodeJson(result, null);
	}

	/**
	 * 解析取消检查接口：每解析若干条记录回调一次，用于在解析大国（上万条记录）时
	 * 响应"取消更新"，避免旧任务因解析耗时十几秒而迟迟不释放更新锁。
	 */
	public interface ParseCancelCheck {
		boolean isCancelled();
	}

	public static List<DataRadioStation> DecodeJson(String result, ParseCancelCheck cancelCheck) {
		List<DataRadioStation> aList = new ArrayList<DataRadioStation>();
		if (result == null || !TextUtils.isGraphic(result)) {
			return aList;
		}
		// 流式解析（JsonReader）：不一次性构建整棵 JSON DOM，且可在任意两条记录之间响应取消。
		// 数据库全量更新的大国响应可达数 MB，org.json 的一次性解析不可中断，
		// 会导致"取消更新"后旧任务还要解析十几秒才释放更新锁。
		JsonReader reader = new JsonReader(new StringReader(result));
		try {
			reader.beginArray();
			int stationIndex = 0;
			while (reader.hasNext()) {
				if (cancelCheck != null && cancelCheck.isCancelled()) {
					Log.d(TAG, "DecodeJson(): cancelled at station " + stationIndex + ", aborting parse");
					return null;
				}
				DataRadioStation aStation = new DataRadioStation();
				aStation.Name = "Unknown Station";
				aStation.StreamUrl = "";
				aStation.RefreshRetryCount = 0;
				String stationId = null;

				reader.beginObject();
				while (reader.hasNext()) {
					String field = reader.nextName();
					switch (field) {
						case "name":
							aStation.Name = reader.nextString();
							break;
						case "url":
							aStation.StreamUrl = reader.nextString();
							break;
						case "stationuuid":
							aStation.StationUuid = reader.nextString();
							break;
						case "id":
							stationId = reader.nextString();
							break;
						case "changeuuid":
							aStation.ChangeUuid = reader.nextString();
							break;
						case "votes":
							aStation.Votes = reader.nextInt();
							break;
						case "refreshretrycount":
							aStation.RefreshRetryCount = reader.nextInt();
							break;
						case "homepage":
							aStation.HomePageUrl = reader.nextString();
							break;
						case "tags":
							aStation.TagsAll = reader.nextString();
							break;
						case "country":
							aStation.Country = reader.nextString();
							break;
						case "countrycode":
							aStation.CountryCode = reader.nextString();
							break;
						case "state":
							aStation.State = reader.nextString();
							break;
						case "favicon":
							aStation.IconUrl = reader.nextString();
							break;
						case "language":
							aStation.Language = reader.nextString();
							break;
						case "lastchangetime":
							aStation.LastChangeTime = reader.nextString();
							break;
						case "clickcount":
							aStation.ClickCount = reader.nextInt();
							break;
						case "clicktrend":
							aStation.ClickTrend = reader.nextInt();
							break;
						case "bitrate":
							aStation.Bitrate = reader.nextInt();
							break;
						case "codec":
							aStation.Codec = reader.nextString();
							break;
						case "lastcheckok":
							aStation.Working = reader.nextInt() != 0;
							break;
						case "hls":
							aStation.Hls = reader.nextInt() != 0;
							break;
						case "DeletedOnServer":
							aStation.DeletedOnServer = reader.nextInt() != 0;
							break;
						default:
							reader.skipValue();
							break;
					}
				}
				reader.endObject();

				// 与旧实现一致：stationuuid 缺失或无效时回退到 id 字段
				if (!aStation.hasValidUuid()) {
					aStation.StationId = stationId;
				}

				aStation.fixStationFields();
				aList.add(aStation);
				stationIndex++;
			}
			reader.endArray();
		} catch (Exception e) {
			Log.e(TAG, "DecodeJson(stream) " + e);
			return null;
		} finally {
			try {
				reader.close();
			} catch (IOException ignored) {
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
					// 历史数据或字段值为 null 时保存的 JSON 会缺键（Android org.json 对
					// put(key, null) 的语义是删除该键），无保护的 getString/getInt 会抛
					// JSONException 导致整条数据被静默丢弃（曾致强制停止后闹钟消失，
					// Issue #65），统一改用 opt 系列容错读取，缺键时由 fixStationFields() 兜底
					aStation.Name = anObject.optString("name", "");
					aStation.StreamUrl = anObject.optString("url", "");
					aStation.StationUuid = anObject.optString("stationuuid", "");
					if (!aStation.hasValidUuid()) {
						aStation.StationId = anObject.optString("id", "");
					}
					aStation.ChangeUuid = anObject.optString("changeuuid", "");
					aStation.Votes = anObject.optInt("votes", 0);
					aStation.RefreshRetryCount = anObject.optInt("refreshretrycount", 0);
					aStation.HomePageUrl = anObject.optString("homepage", "");
					aStation.TagsAll = anObject.optString("tags", "");
					aStation.Country = anObject.optString("country", "");
					aStation.CountryCode = anObject.optString("countrycode", "");
					aStation.State = anObject.optString("state", "");
					aStation.IconUrl = anObject.optString("favicon", "");
					aStation.Language = anObject.optString("language", "");
					aStation.LastChangeTime = anObject.optString("lastchangetime", "");
					aStation.ClickCount = anObject.optInt("clickcount", 0);
					aStation.ClickTrend = anObject.optInt("clicktrend", 0);
					aStation.Bitrate = anObject.optInt("bitrate", 0);
					aStation.Codec = anObject.optString("codec", "");
					aStation.Working = anObject.optInt("lastcheckok", 1) != 0;
					aStation.DeletedOnServer = anObject.optInt("DeletedOnServer", 0) != 0;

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
				obj.put("id", nullToEmpty(StationId));
			} else {
				obj.put("stationuuid", StationUuid);
			}
			// 可空字符串统一写空串：put(key, null) 会删除键导致 JSON 缺键，
			// 反序列化方将拿到不完整数据（曾致闹钟电台恢复失败，Issue #65）
			obj.put("changeuuid",nullToEmpty(ChangeUuid));
			obj.put("name",nullToEmpty(Name));
			obj.put("homepage",nullToEmpty(HomePageUrl));
			obj.put("url",nullToEmpty(StreamUrl));
			obj.put("favicon",nullToEmpty(IconUrl));
			obj.put("country",nullToEmpty(Country));
			obj.put("countrycode",nullToEmpty(CountryCode));
			obj.put("state",nullToEmpty(State));
			obj.put("tags",nullToEmpty(TagsAll));
			obj.put("language",nullToEmpty(Language));
			obj.put("clickcount",ClickCount);
			obj.put("clicktrend",ClickTrend);
			if (RefreshRetryCount > 0) {
				obj.put("refreshretrycount", RefreshRetryCount);
			}
			obj.put("votes",Votes);
			obj.put("bitrate",""+Bitrate);
			obj.put("codec",nullToEmpty(Codec));
			obj.put("lastcheckok",Working ? "1" : "0");
			obj.put("DeletedOnServer",DeletedOnServer ? "1" : "0");
			return obj;
		} catch (JSONException e) {
			Log.e(TAG, "toJson() "+e);
		}

		return null;
	}

	/** org.json 的 put(key, null) 会删除键；可空字符串统一写空串保证 JSON 往返完整 */
	private static String nullToEmpty(String value) {
		return value != null ? value : "";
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
