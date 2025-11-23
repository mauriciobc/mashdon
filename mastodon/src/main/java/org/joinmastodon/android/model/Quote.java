package org.joinmastodon.android.model;

import com.google.gson.JsonElement;
import com.google.gson.annotations.SerializedName;

import org.joinmastodon.android.api.ObjectValidationException;
import org.joinmastodon.android.api.RequiredField;
import org.parceler.Parcel;

/**
 * Represents the quote relationship between two statuses.
 *
 * Some servers that do not support the Mastodon quote API yet might still embed a {@link Status}
 * as the {@code quote} field. In those cases we convert the payload into an accepted {@link Quote}
 * with a populated {@link #quotedStatus} during deserialisation.
 */
@Parcel
public class Quote extends BaseModel{
	@RequiredField
	public State state=State.UNAUTHORIZED;
	@SerializedName("quoted_status")
	public Status quotedStatus;
	@SerializedName("quoted_status_id")
	public String quotedStatusId;

	public transient boolean filterRevealed;
	public transient boolean spoilerRevealed;
	public transient boolean sensitiveRevealed;
	public transient boolean textExpanded;
	public transient boolean textExpandable;
	public transient JsonElement rawJson;

	@Override
	public void postprocess() throws ObjectValidationException{
		super.postprocess();
		if(quotedStatus!=null)
			quotedStatus.postprocess();
	}

	public enum State{
		@SerializedName("pending")
		PENDING,
		@SerializedName("accepted")
		ACCEPTED,
		@SerializedName("rejected")
		REJECTED,
		@SerializedName("revoked")
		REVOKED,
		@SerializedName("deleted")
		DELETED,
		@SerializedName("unauthorized")
		UNAUTHORIZED
	}
}

