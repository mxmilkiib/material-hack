package io.github.mxmilkiib.materialistic.widget;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import io.github.mxmilkiib.materialistic.data.Item;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class StoryRecyclerViewAdapterVoteTest {

    @Test
    public void successfulVoteIncrementsScore() {
        Item item = mock(Item.class);

        new StoryRecyclerViewAdapter.VoteCallback(null, 0, item).onDone(true);

        verify(item).incrementScore();
        verify(item).clearPendingVoted();
    }

    @Test
    public void failedVoteDoesNotIncrementScore() {
        Item item = mock(Item.class);

        new StoryRecyclerViewAdapter.VoteCallback(null, 0, item).onDone(false);

        verify(item, never()).incrementScore();
        verify(item).clearPendingVoted();
    }
}
