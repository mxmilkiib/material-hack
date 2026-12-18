package io.github.mxmilkiib.materialistic.widget;

import android.content.Context;
import android.content.ContextWrapper;

import androidx.recyclerview.widget.RecyclerView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.mxmilkiib.materialistic.ActivityComponent;
import io.github.mxmilkiib.materialistic.Injectable;
import io.github.mxmilkiib.materialistic.MultiPaneListener;
import io.github.mxmilkiib.materialistic.data.Item;
import io.github.mxmilkiib.materialistic.data.WebItem;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class StoryRecyclerViewAdapterTest {
    private StoryRecyclerViewAdapter adapter;

    @Before
    public void setUp() {
        adapter = new StoryRecyclerViewAdapter(new TestContext(RuntimeEnvironment.getApplication()));
    }

    @Test
    public void filteredModeProjectsOnlyAddedRowsInRankOrder() {
        Item[] oldItems = new Item[]{item("1", 1, 0), item("2", 2, 1)};
        adapter.setItems(oldItems);

        Item insertedFirst = item("3", 3, 0);
        Item retainedFirst = item("1", 1, 1);
        Item insertedSecond = item("4", 4, 2);
        Item retainedSecond = item("2", 2, 3);
        adapter.setItems(new Item[]{insertedFirst, retainedFirst, insertedSecond, retainedSecond});

        adapter.setShowAll(false);

        assertEquals(4, adapter.getItems().size());
        assertEquals(2, adapter.mAdded.size());
        assertEquals(2, adapter.getItemCount());
        assertEquals("3", adapter.getItem(0).getId());
        assertEquals("4", adapter.getItem(1).getId());
        assertSame(insertedFirst, adapter.getItem(0));
        assertSame(insertedSecond, adapter.getItem(1));
    }

    @Test
    public void loadedRowsNotifyFilteredPosition() {
        Item[] oldItems = new Item[]{item("1", 1, 0), item("2", 2, 1)};
        adapter.setItems(oldItems);

        Item insertedFirst = item("3", 3, 0);
        Item retainedFirst = item("1", 1, 1);
        Item insertedSecond = item("4", 4, 2);
        Item retainedSecond = item("2", 2, 3);
        adapter.setItems(new Item[]{insertedFirst, retainedFirst, insertedSecond, retainedSecond});
        adapter.setShowAll(false);

        RecordingObserver observer = new RecordingObserver();
        adapter.registerAdapterDataObserver(observer);

        adapter.onItemLoaded(insertedSecond, adapter.mFavoriteRevision);

        assertEquals(1, observer.positions.size());
        assertEquals(1, observer.positions.get(0).intValue());
    }

    @Test
    public void favoriteEventsDoNotRewriteHydrationRevision() {
        Item item = favoriteItem("1", 1, 0);

        adapter.onFavoriteAdded(item);
        adapter.onFavoriteRemoved(item);
        adapter.onFavoritesCleared();

        verify(item, never()).setLocalRevision(anyInt());
    }

    @Test
    public void preClearFavoriteStateDoesNotSurviveClear() {
        Item item = favoriteItem("1", 1, 0);
        adapter.setItems(new Item[]{item});
        int hydrationRevision = adapter.mFavoriteRevision;

        adapter.onFavoriteAdded(item);
        adapter.onFavoritesCleared();
        item.setFavorite(true);
        adapter.onItemLoaded(item, hydrationRevision);

        assertFalse(item.isFavorite());
    }

    @Test
    public void postClearFavoriteStateSurvivesHydration() {
        Item item = favoriteItem("1", 1, 0);
        adapter.setItems(new Item[]{item});

        adapter.onFavoritesCleared();
        adapter.onFavoriteAdded(item);
        item.setFavorite(false);
        adapter.onItemLoaded(item, adapter.mFavoriteRevision);

        assertTrue(item.isFavorite());
    }

    @Test
    public void postClearHydrationKeepsDatabaseFavoriteState() {
        Item item = favoriteItem("1", 1, 0);
        adapter.setItems(new Item[]{item});

        adapter.onFavoritesCleared();
        item.setFavorite(true);
        adapter.onItemLoaded(item, adapter.mFavoriteRevision);

        assertTrue(item.isFavorite());
    }

    private static Item item(String id, long longId, int rank) {
        Item item = mock(Item.class);
        when(item.getId()).thenReturn(id);
        when(item.getLongId()).thenReturn(longId);
        when(item.getRank()).thenReturn(rank);
        return item;
    }

    private static Item favoriteItem(String id, long longId, int rank) {
        Item item = item(id, longId, rank);
        AtomicBoolean favorite = new AtomicBoolean();
        when(item.isFavorite()).thenAnswer(invocation -> favorite.get());
        doAnswer(invocation -> {
            favorite.set(invocation.getArgument(0));
            return null;
        }).when(item).setFavorite(anyBoolean());
        return item;
    }

    private static class RecordingObserver extends RecyclerView.AdapterDataObserver {
        final List<Integer> positions = new ArrayList<>();

        @Override
        public void onItemRangeChanged(int positionStart, int itemCount) {
            for (int i = 0; i < itemCount; i++) {
                positions.add(positionStart + i);
            }
        }

        @Override
        public void onItemRangeChanged(int positionStart, int itemCount, Object payload) {
            onItemRangeChanged(positionStart, itemCount);
        }
    }

    private static class TestContext extends ContextWrapper implements Injectable, MultiPaneListener {
        TestContext(Context base) {
            super(base);
        }

        @Override
        public ActivityComponent getActivityComponent() {
            return ((Injectable) getApplicationContext()).getActivityComponent();
        }

        @Override
        public void onItemSelected(WebItem item) {
            // no-op
        }

        @Override
        public WebItem getSelectedItem() {
            return null;
        }

        @Override
        public boolean isMultiPane() {
            return false;
        }
    }
}
