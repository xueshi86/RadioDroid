package net.programmierecke.radiodroid2;

import android.content.Context;
import android.content.res.Resources;
import android.os.Bundle;
import android.telephony.TelephonyManager;
import android.os.Build;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;

import net.programmierecke.radiodroid2.interfaces.IFragmentRefreshable;
import net.programmierecke.radiodroid2.interfaces.IFragmentSearchable;
import net.programmierecke.radiodroid2.station.FragmentLocalStations;
import net.programmierecke.radiodroid2.station.FragmentRecentlyChanged;
import net.programmierecke.radiodroid2.station.FragmentTopClick;
import net.programmierecke.radiodroid2.station.FragmentTopVote;
import net.programmierecke.radiodroid2.station.StationsFilter;

import java.util.ArrayList;
import java.util.List;

public class FragmentTabs extends Fragment implements IFragmentRefreshable, IFragmentSearchable {

    // Note: the actual order of tabs is defined
    // further down when populating the ViewPagerAdapter
    private static final int IDX_LOCAL = 0;
    private static final int IDX_TOP_CLICK = 1;
    private static final int IDX_TOP_VOTE = 2;
    private static final int IDX_CHANGED_LATELY = 3;
    private static final int IDX_MULTI_SEARCH = 4;

    public static ViewPager2 viewPager;

    private String queuedSearchQuery;
    private StationsFilter.SearchStyle queuedSearchStyle;

    private Fragment[] fragments = new Fragment[5];
    private ViewPagerAdapter viewPagerAdapter;

    @Nullable
    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View x = inflater.inflate(R.layout.layout_tabs, null);
        final TabLayout tabLayout = getActivity().findViewById(R.id.tabs);
        viewPager = (ViewPager2) x.findViewById(R.id.viewpager);

        setupViewPager(viewPager);

        viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                if (getActivity() != null) {
                    getActivity().invalidateOptionsMenu();
                }
            }
        });

        if (queuedSearchQuery != null) {
            Log.d("TABS", "do queued search by name:"+ queuedSearchQuery);
            search(queuedSearchStyle, queuedSearchQuery);
            queuedSearchQuery = null;
            queuedSearchStyle = StationsFilter.SearchStyle.ByName;
        }

        // TabLayout 与 ViewPager2 的联动（替代已过时的 FragmentPagerAdapter + setupWithViewPager）
        if (getContext() != null) {
            new TabLayoutMediator(tabLayout, viewPager,
                    (tab, position) -> tab.setText(viewPagerAdapter.pageTitleText(position)))
                    .attach();
        }

        return x;
    }

    @Override
    public void onResume() {
        super.onResume();

        final TabLayout tabLayout = getActivity().findViewById(R.id.tabs);
        tabLayout.setVisibility(View.VISIBLE);
    }

    @Override
    public void onPause() {
        super.onPause();

        final TabLayout tabLayout = getActivity().findViewById(R.id.tabs);
        tabLayout.setVisibility(View.GONE);
    }

    public Fragment getCurrentVisibleFragment() {
        if (viewPager != null && viewPagerAdapter != null) {
            int currentItem = viewPager.getCurrentItem();
            if (currentItem >= 0 && currentItem < viewPagerAdapter.mFragmentList.size()) {
                // ViewPager2 实际显示的是 FragmentManager 按 FragmentStateAdapter tag 规则
                // 复用的实例；FragmentTabs 视图重建后 mFragmentList 里的新实例并不会显示
                // （无 view、无数据），必须按 "f"+itemId 取真正显示中的实例，否则
                // 工具栏排序等操作会落在未 attach 的实例上而失效
                String tag = "f" + viewPagerAdapter.getItemId(currentItem);
                Fragment shown = getChildFragmentManager().findFragmentByTag(tag);
                if (shown != null) {
                    return shown;
                }
                return viewPagerAdapter.mFragmentList.get(currentItem);
            }
        }
        return null;
    }

    /**
     * 提供"本地电台"页实例，供 ActivityMain 在无播放历史时获取用户当前显示的本地电台列表。
     */
    /**
     * 提供"本地电台"页实例，供 ActivityMain 在无播放历史时获取用户当前显示的本地电台列表。
     *
     * <p>不能用 {@code IDX_LOCAL} 直接当 adapter 下标：「本地电台」页只有在能取到国家码时才加入
     * 页签，WiFi-only 设备（{@code getCountryCode()} 为 null）下该页不存在，{@code mFragmentList}
     * 整体左移，按 {@code IDX_LOCAL} 定位会拿到「访问排行」页。
     *
     * <p>返回 null 表示该页当前不可用（未加入页签，或尚未 attach），调用方应走数据库兜底查询。
     */
    public FragmentLocalStations getLocalStationsFragment() {
        if (viewPagerAdapter == null) {
            return null;
        }
        int index = viewPagerAdapter.indexOf(fragments[IDX_LOCAL]);
        if (index < 0) {
            return null;
        }
        // FragmentStateAdapter 实际显示的是 FragmentManager 按 "f"+itemId tag 复用的实例；
        // 配置重建后 fragments[] 里的新实例并未被 attach，直接返回它会拿到空列表
        Fragment shown = getChildFragmentManager().findFragmentByTag("f" + viewPagerAdapter.getItemId(index));
        return shown instanceof FragmentLocalStations ? (FragmentLocalStations) shown : null;
    }

    private String getCountryCode() {
        Context ctx = getContext();
        String countryCode = null;
        if (ctx != null) {
            TelephonyManager tm = (TelephonyManager) ctx.getSystemService(Context.TELEPHONY_SERVICE);
            countryCode = tm.getNetworkCountryIso();
            Log.d("MAIN", "Network country code: '" + countryCode + "'");
            if (countryCode != null && countryCode.length() == 2) {
                return countryCode;
            }
            countryCode = tm.getSimCountryIso();
            Log.d("MAIN", "Sim country code: '" + countryCode + "'");
            if (countryCode != null && countryCode.length() == 2) {
                return countryCode;
            }
            // getLocales() 为 API 24+；Android 6.0 回落到旧 locale 字段（已过时但仍是唯一选择）
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                countryCode = ctx.getResources().getConfiguration().getLocales().get(0).getCountry();
            } else {
                countryCode = legacyLocaleCountry(ctx);
            }
            Log.d("MAIN", "Locale: '" + countryCode + "'");
            if (countryCode != null && countryCode.length() == 2) {
                return countryCode;
            }
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private static String legacyLocaleCountry(Context ctx) {
        return ctx.getResources().getConfiguration().locale.getCountry();
    }

    private void setupViewPager(ViewPager2 viewPager) {
        String countryCode = getCountryCode();

        fragments[IDX_LOCAL] = new FragmentLocalStations();
        fragments[IDX_TOP_CLICK] = new FragmentTopClick();
        fragments[IDX_TOP_VOTE] = new FragmentTopVote();
        fragments[IDX_CHANGED_LATELY] = new FragmentRecentlyChanged();
        fragments[IDX_MULTI_SEARCH] = new net.programmierecke.radiodroid2.station.FragmentMultiSearch();

        for (int i=0;i<fragments.length;i++) {
            Bundle bundle = new Bundle();
            fragments[i].setArguments(bundle);
        }

        viewPagerAdapter = new ViewPagerAdapter(this);
        if (countryCode != null){
            viewPagerAdapter.addFragment(fragments[IDX_LOCAL], R.string.action_local);
        }
        viewPagerAdapter.addFragment(fragments[IDX_TOP_CLICK], R.string.action_top_click);
        viewPagerAdapter.addFragment(fragments[IDX_TOP_VOTE], R.string.action_top_vote);
        viewPagerAdapter.addFragment(fragments[IDX_CHANGED_LATELY], R.string.action_changed_lately);
        viewPagerAdapter.addFragment(fragments[IDX_MULTI_SEARCH], R.string.action_search);
        viewPager.setAdapter(viewPagerAdapter);
    }

    public void search(StationsFilter.SearchStyle searchStyle, final String query) {
        Log.d("TABS","Search = "+ query + " searchStyle="+searchStyle);
        if (viewPager != null && viewPagerAdapter != null) {
            Log.d("TABS","a Search = "+ query);
            int searchIndex = viewPagerAdapter.mFragmentList.size() - 1;
            viewPager.setCurrentItem(searchIndex, false);
        } else {
            Log.d("TABS","b Search = "+ query);
            queuedSearchQuery = query;
            queuedSearchStyle = searchStyle;
        }
    }

    @Override
    public void Refresh() {
        Fragment fragment = getCurrentVisibleFragment();
        if (fragment instanceof IFragmentRefreshable) {
            ((IFragmentRefreshable) fragment).Refresh();
        }
    }

    class ViewPagerAdapter extends FragmentStateAdapter {
        private final List<Fragment> mFragmentList = new ArrayList<>();
        private final List<Integer> mFragmentTitleList = new ArrayList<Integer>();

        ViewPagerAdapter(FragmentTabs fragment) {
            super(fragment);
        }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            return mFragmentList.get(position);
        }

        @Override
        public int getItemCount() {
            return mFragmentList.size();
        }

        public void addFragment(Fragment fragment, int title) {
            mFragmentList.add(fragment);
            mFragmentTitleList.add(title);
        }

        CharSequence pageTitleText(int position) {
            Resources res = getResources();
            return res.getString(mFragmentTitleList.get(position));
        }

        /** 返回该 Fragment 在 adapter 中的实际下标，未加入时返回 -1 */
        int indexOf(Fragment fragment) {
            return mFragmentList.indexOf(fragment);
        }
    }
}
