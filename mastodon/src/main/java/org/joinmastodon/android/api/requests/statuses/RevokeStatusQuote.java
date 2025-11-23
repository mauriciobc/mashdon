package org.joinmastodon.android.api.requests.statuses;

import org.joinmastodon.android.api.MastodonAPIRequest;
import org.joinmastodon.android.model.Status;

public class RevokeStatusQuote extends MastodonAPIRequest<Status>{
	public RevokeStatusQuote(String statusId, String quoteId){
		super(HttpMethod.POST, "/statuses/"+statusId+"/quotes/"+quoteId+"/revoke", Status.class);
		setRequestBody(new Object());
	}
}

