package org.joinmastodon.android.fragments.discover;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.View;
import android.view.inputmethod.InputMethodManager;

import org.joinmastodon.android.GlobalUserPreferences;
import org.joinmastodon.android.R;
import org.joinmastodon.android.algorithm.LocalPostRepository;
import org.joinmastodon.android.algorithm.QueryExpander;
import org.joinmastodon.android.algorithm.SemanticSearchEngine;
import org.joinmastodon.android.algorithm.SynonymDatabase;
import org.joinmastodon.android.api.requests.search.GetSearchResults;
import org.joinmastodon.android.api.session.AccountSession;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.utils.MastodonLanguage;
import org.joinmastodon.android.fragments.BaseStatusListFragment;
import org.joinmastodon.android.fragments.ProfileFragment;
import org.joinmastodon.android.fragments.ThreadFragment;
import org.joinmastodon.android.model.Account;
import org.joinmastodon.android.model.FilterContext;
import org.joinmastodon.android.model.Hashtag;
import org.joinmastodon.android.model.Instance;
import org.joinmastodon.android.model.SearchResult;
import org.joinmastodon.android.model.SearchResults;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.ui.displayitems.AccountStatusDisplayItem;
import org.joinmastodon.android.ui.displayitems.HashtagStatusDisplayItem;
import org.joinmastodon.android.ui.displayitems.StatusDisplayItem;
import org.joinmastodon.android.ui.utils.UiUtils;
import org.parceler.Parcels;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.stream.Collectors;

import me.grishka.appkit.Nav;
import me.grishka.appkit.api.Callback;
import me.grishka.appkit.api.ErrorResponse;
import me.grishka.appkit.api.SimpleCallback;
import me.grishka.appkit.utils.V;

public class SearchFragment extends BaseStatusListFragment<SearchResult> {
	private static final String TAG = "SearchFragment";
	private String currentQuery;
	private List<StatusDisplayItem> prevDisplayItems;
	private EnumSet<SearchResult.Type> currentFilter = EnumSet.allOf(SearchResult.Type.class);
	private List<SearchResult> unfilteredResults = Collections.emptyList();
	private InputMethodManager imm;

	private volatile SemanticSearchEngine semanticSearchEngine;
	private volatile LocalPostRepository localPostRepository;
	private boolean semanticSearchEnabled = true;
	private volatile boolean engineReady = false;
	private ExecutorService backgroundExecutor;

	public SearchFragment() {
		setLayout(R.layout.fragment_search);
	}

	@Override
	public void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N)
			setRetainInstance(true);
		setEmptyText(R.string.sk_recent_searches_placeholder);
		setHasOptionsMenu(true);

		// Initialize background executor for async tasks
		backgroundExecutor = Executors.newSingleThreadExecutor();

		// Initialize semantic search engine in background
		Context ctx = getActivity() != null ? getActivity().getApplicationContext() : null;
		String accountId = accountID; // Store accountID for use in executor
		if (ctx != null && backgroundExecutor != null && !backgroundExecutor.isShutdown()
				&& !backgroundExecutor.isTerminated()) {
			try {
				backgroundExecutor.execute(() -> {
					SynonymDatabase db = SynonymDatabase.getInstance();
					db.loadFromResources(ctx);

					// Configure language resolver for better language detection
					try {
						AccountSession session = AccountSessionManager.getInstance().getAccount(accountId);
						if (session != null) {
							Optional<Instance> instanceOpt = session.getInstance();
							if (instanceOpt.isPresent()) {
								MastodonLanguage.LanguageResolver resolver = new MastodonLanguage.LanguageResolver(
										instanceOpt.get());
								db.setLanguageResolver(resolver);
							}
						}
					} catch (Exception e) {
						// If language resolver setup fails, continue without it
						// Database will use Locale.getDefault() as fallback
					}

					QueryExpander expander = new QueryExpander(db);
					SemanticSearchEngine engine = new SemanticSearchEngine(expander);
					LocalPostRepository repository = new LocalPostRepository();
					boolean ready = true;

					// Post final assignments to UI thread only if fragment is still active
					Activity activity = getActivity();
					if (activity != null && isAdded() && !isDetached()) {
						activity.runOnUiThread(() -> {
							if (isAdded() && !isDetached()) {
								semanticSearchEngine = engine;
								localPostRepository = repository;
								engineReady = ready;
							}
						});
					}
				});
			} catch (RejectedExecutionException e) {
				// Executor was shut down, fragment likely destroyed
				android.util.Log.d(TAG, "Executor rejected task during initialization, fragment likely destroyed");
			}
		}

		loadData();
	}

	@Override
	public void onCreateOptionsMenu(Menu menu, MenuInflater inflater) {
		super.onCreateOptionsMenu(menu, inflater);
		menu.add(0, 1001, 0, R.string.semantic_search_toggle)
				.setCheckable(true)
				.setChecked(semanticSearchEnabled)
				.setOnMenuItemClickListener(item -> {
					semanticSearchEnabled = !semanticSearchEnabled;
					item.setChecked(semanticSearchEnabled);
					if (currentQuery != null) {
						refreshing = true;
						loadData();
					}
					return true;
				});
	}

	@Override
	public void onAttach(Activity activity) {
		super.onAttach(activity);
		imm = activity.getSystemService(InputMethodManager.class);
	}

	@Override
	public void onDestroy() {
		super.onDestroy();
		// Shutdown executor to prevent tasks from running after fragment destruction
		if (backgroundExecutor != null && !backgroundExecutor.isShutdown()) {
			backgroundExecutor.shutdownNow();
		}
	}

	@Override
	protected List<StatusDisplayItem> buildDisplayItems(SearchResult s) {
		return switch (s.type) {
			case ACCOUNT -> Collections.singletonList(new AccountStatusDisplayItem(s.id, this, s.account));
			case HASHTAG -> Collections.singletonList(new HashtagStatusDisplayItem(s.id, this, s.hashtag));
			case STATUS ->
				StatusDisplayItem.buildItems(this, s.status, accountID, s, knownAccounts, FilterContext.PUBLIC, 0);
		};
	}

	@Override
	protected void addAccountToKnown(SearchResult s) {
		Account acc = switch (s.type) {
			case ACCOUNT -> s.account;
			case STATUS -> s.status.account;
			case HASHTAG -> null;
		};
		if (acc != null && !knownAccounts.containsKey(acc.id))
			knownAccounts.put(acc.id, acc);
	}

	@Override
	public void onItemClick(String id) {
		SearchResult res = getResultByID(id);
		if (res == null)
			return;
		switch (res.type) {
			case ACCOUNT -> {
				Bundle args = new Bundle();
				args.putString("account", accountID);
				args.putParcelable("profileAccount", Parcels.wrap(res.account));
				Nav.go(getActivity(), ProfileFragment.class, args);
			}
			case HASHTAG -> UiUtils.openHashtagTimeline(getActivity(), accountID, res.hashtag);
			case STATUS -> {
				Status status = res.status.getContentStatus();
				Bundle args = new Bundle();
				args.putString("account", accountID);
				args.putParcelable("status", Parcels.wrap(status));
				if (status.inReplyToAccountId != null && knownAccounts.containsKey(status.inReplyToAccountId))
					args.putParcelable("inReplyToAccount", Parcels.wrap(knownAccounts.get(status.inReplyToAccountId)));
				Nav.go(getActivity(), ThreadFragment.class, args);
			}
		}
		if (res.type != SearchResult.Type.STATUS)
			AccountSessionManager.getInstance().getAccount(accountID).getCacheController().putRecentSearch(res);
	}

	@Override
	protected void doLoadData(int _offset, int count) {
		GetSearchResults.Type type;
		if (currentFilter.size() == 1) {
			type = switch (currentFilter.iterator().next()) {
				case ACCOUNT -> GetSearchResults.Type.ACCOUNTS;
				case HASHTAG -> GetSearchResults.Type.HASHTAGS;
				case STATUS -> GetSearchResults.Type.STATUSES;
			};
		} else {
			type = null;
		}
		if (currentQuery == null) {
			dataLoaded();
			return;
		}

		// If semantic search is enabled and engine is ready, perform semantic search
		// first
		if (semanticSearchEnabled && engineReady && semanticSearchEngine != null && localPostRepository != null) {
			// Perform semantic search on local cache in background
			// Capture local references to avoid accessing fragment fields from background
			// thread
			SemanticSearchEngine engine = semanticSearchEngine;
			LocalPostRepository repository = localPostRepository;
			String query = currentQuery;
			String accId = accountID;

			// Use async callback-based API to avoid blocking
			repository.getAllCachedPosts(accId, new Callback<List<Status>>() {
				@Override
				public void onSuccess(List<Status> localPosts) {
					// Execute semantic search in background thread
					// Guard against RejectedExecutionException if executor was shut down
					if (backgroundExecutor != null && !backgroundExecutor.isShutdown()
							&& !backgroundExecutor.isTerminated()) {
						try {
							backgroundExecutor.execute(() -> {
								// Check if fragment is still active before proceeding
								if (!isAdded() || isDetached()) {
									return;
								}

								if (localPosts != null && !localPosts.isEmpty()) {
									List<SemanticSearchEngine.SearchResultWithScore> semanticResults = engine
											.search(query, localPosts, 50);

									// Filter to only STATUS results, preserving scores
									List<SemanticSearchEngine.SearchResultWithScore> filteredSemanticResults = semanticResults
											.stream()
											.filter(scored -> scored.result != null
													&& scored.result.type == SearchResult.Type.STATUS)
											.collect(Collectors.toList());

									// Now fetch API results and merge, passing scores directly
									// fetchAndMergeResults will handle UI thread posting and lifecycle checks
									fetchAndMergeResults(type, _offset, count, filteredSemanticResults);
								} else {
									// No local posts, just do API search
									fetchAndMergeResults(type, _offset, count, Collections.emptyList());
								}
							});
						} catch (RejectedExecutionException e) {
							// Executor was shut down, fragment likely destroyed - fall back to API-only
							// search
							android.util.Log.d(TAG,
									"Executor rejected task during semantic search, falling back to API-only search");
							fetchAndMergeResults(type, _offset, count, Collections.emptyList());
						}
					} else {
						// Executor is unavailable, fall back to API-only search
						fetchAndMergeResults(type, _offset, count, Collections.emptyList());
					}
				}

				@Override
				public void onError(ErrorResponse error) {
					// Log error and fall back to API-only search
					android.util.Log.w(TAG, "Failed to load cached posts for semantic search: " + error);
					fetchAndMergeResults(type, _offset, count, Collections.emptyList());
				}
			});
		} else {
			// Semantic search disabled or not ready, use standard API search
			fetchAndMergeResults(type, _offset, count, Collections.emptyList());
		}
	}

	private void fetchAndMergeResults(GetSearchResults.Type type, int offset, int count,
			List<SemanticSearchEngine.SearchResultWithScore> semanticResults) {
		String maxID = null;
		// TODO server-side bug
		/*
		 * int offset=0;
		 * if(_offset>0){
		 * if(type==GetSearchResults.Type.STATUSES){
		 * if(!preloadedData.isEmpty())
		 * maxID=preloadedData.get(preloadedData.size()-1).status.id;
		 * else if(!data.isEmpty())
		 * maxID=data.get(data.size()-1).status.id;
		 * }else{
		 * offset=_offset;
		 * }
		 * }
		 */

		currentRequest = new GetSearchResults(currentQuery, type, type == null, maxID, offset, type == null ? 0 : count)
				.setCallback(new SimpleCallback<SearchResults>(this) {
					@Override
					public void onSuccess(SearchResults result) {
						ArrayList<SearchResult> results = new ArrayList<>();

						// Add semantic search results first (if any)
						if (!semanticResults.isEmpty() && semanticSearchEngine != null) {
							// Convert API results to SearchResult for merging
							List<SearchResult> apiResults = new ArrayList<>();
							if (result.accounts != null) {
								for (Account acc : result.accounts)
									apiResults.add(new SearchResult(acc));
							}
							if (result.hashtags != null) {
								for (Hashtag tag : result.hashtags)
									apiResults.add(new SearchResult(tag));
							}
							if (result.statuses != null) {
								for (Status status : result.statuses)
									apiResults.add(new SearchResult(status));
							}

							// Merge semantic and API results, preserving original scores
							List<SemanticSearchEngine.SearchResultWithScore> merged = semanticSearchEngine
									.mergeResults(semanticResults, apiResults);

							// Convert back to SearchResult
							// Filter out duplicate statuses that are already loaded
							Set<String> alreadyLoadedStatuses = data.stream()
									.filter(r -> r.type == SearchResult.Type.STATUS)
									.map(r -> r.status.id)
									.collect(Collectors.toSet());

							int skippedNulls = 0;
							for (SemanticSearchEngine.SearchResultWithScore scored : merged) {
								if (scored != null && scored.result != null) {
									// Filter out duplicate statuses that are already loaded
									if (scored.result.type == SearchResult.Type.STATUS
											&& alreadyLoadedStatuses.contains(scored.result.status.id)) {
										continue;
									}
									results.add(scored.result);
								} else {
									skippedNulls++;
								}
							}
							if (skippedNulls > 0) {
								android.util.Log.w("SearchFragment",
										"Skipped " + skippedNulls + " null search results during merge");
							}
						} else {
							// Standard API results only
							if (result.accounts != null) {
								for (Account acc : result.accounts)
									results.add(new SearchResult(acc));
							}
							if (result.hashtags != null) {
								for (Hashtag tag : result.hashtags)
									results.add(new SearchResult(tag));
							}
							if (result.statuses != null) {
								Set<String> alreadyLoadedStatuses = data.stream()
										.filter(r -> r.type == SearchResult.Type.STATUS).map(r -> r.status.id)
										.collect(Collectors.toSet());
								for (Status status : result.statuses) {
									if (!alreadyLoadedStatuses.contains(status.id))
										results.add(new SearchResult(status));
								}
							}
						}

						prevDisplayItems = new ArrayList<>(displayItems);
						unfilteredResults = results;
						boolean wasRefreshing = refreshing;
						onDataLoaded(filterSearchResults(results), type != null && !results.isEmpty());
						if (wasRefreshing)
							list.scrollToPosition(0);
					}
				})
				.setTimeout(180000) // 3 minutes (searches can take a long time)
				.exec(accountID);
	}

	@Override
	public void updateList() {
		if (prevDisplayItems == null) {
			super.updateList();
			return;
		}
		UiUtils.updateList(prevDisplayItems, displayItems, list, adapter,
				(i1, i2) -> i1.parentID.equals(i2.parentID) && i1.index == i2.index && i1.getType() == i2.getType());
		imgLoader.forceUpdateImages();
		prevDisplayItems = null;
	}

	public void setQuery(String q, SearchResult.Type filter) {
		if (q.isBlank()) {
			setEmptyText(R.string.sk_recent_searches_placeholder);
			return;
		}
		if (currentRequest != null) {
			currentRequest.cancel();
			currentRequest = null;
		}
		currentQuery = q;
		setEmptyText(R.string.no_search_results);
		if (filter == null)
			currentFilter = EnumSet.allOf(SearchResult.Type.class);
		else
			currentFilter = EnumSet.of(filter);
		refreshing = true;
		loadData();
	}

	private void setFilter(EnumSet<SearchResult.Type> filter) {
		if (filter.equals(currentFilter))
			return;
		currentFilter = filter;
		// This can be optimized by not rebuilding display items every time filter is
		// changed, but I'm too lazy
		prevDisplayItems = new ArrayList<>(displayItems);
		refreshing = true;
		onDataLoaded(filterSearchResults(unfilteredResults), false);
	}

	private List<SearchResult> filterSearchResults(List<SearchResult> input) {
		if (currentFilter.size() == SearchResult.Type.values().length)
			return input;
		return input.stream().filter(sr -> currentFilter.contains(sr.type)).collect(Collectors.toList());
	}

	protected SearchResult getResultByID(String id) {
		for (SearchResult s : data) {
			if (s.id.equals(id)) {
				return s;
			}
		}
		return null;
	}

	@Override
	public void onScrollStarted() {
		super.onScrollStarted();
		if (imm.isActive()) {
			imm.hideSoftInputFromWindow(getActivity().getWindow().getDecorView().getWindowToken(), 0);
		}
	}

	public void clear() {
		data.clear();
		preloadedData.clear();
		adapter.notifyDataSetChanged();
		V.setVisibilityAnimated(content, View.GONE);
	}

	@Override
	public Uri getWebUri(Uri.Builder base) {
		Uri.Builder searchUri = base.path("/search");
		return isInstanceAkkoma()
				? searchUri.appendQueryParameter("query", currentQuery).build()
				: searchUri.build();
	}

	@FunctionalInterface
	public interface ProgressVisibilityListener {
		void onProgressVisibilityChanged(boolean visible);
	}
}
