package com.example.cotalkproject.ui.contacts;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.cotalkproject.R;
import com.example.cotalkproject.model.Member;
import com.example.cotalkproject.ui.widget.AvatarView;
import com.example.cotalkproject.util.AvatarLoader;

import java.util.ArrayList;
import java.util.List;

public class MemberAdapter extends RecyclerView.Adapter<MemberAdapter.ViewHolder> {

    public interface MemberActionListener {
        boolean showAction(Member member);

        void onAction(Member member);
    }

    private final List<Member> members = new ArrayList<>();
    private final AvatarLoader avatarLoader;
    private long sessionId;
    private String selfUserId = "";
    private MemberActionListener actionListener;

    public MemberAdapter(AvatarLoader avatarLoader) {
        this.avatarLoader = avatarLoader;
    }

    public void setMemberActionListener(MemberActionListener listener) {
        this.actionListener = listener;
        notifyDataSetChanged();
    }

    public void setSessionId(long sessionId) {
        this.sessionId = sessionId;
    }

    public void setMembers(List<Member> newMembers) {
        members.clear();
        if (newMembers != null) {
            members.addAll(newMembers);
        }
        notifyDataSetChanged();
    }

    public void setSelfUserId(String selfUserId) {
        this.selfUserId = selfUserId == null ? "" : selfUserId;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_member, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Member member = members.get(position);
        bindAvatar(holder.tvAvatar, member);
        holder.tvName.setText(member.nickname);
        String username = member.username == null ? "" : member.username.trim();
        holder.tvUsername.setText(username.isEmpty() ? "" : "@" + username);
        holder.tvUsername.setVisibility(username.isEmpty()
                ? View.GONE : View.VISIBLE);
        holder.tvAi.setVisibility(member.ai ? View.VISIBLE : View.GONE);
        holder.tvAi.setText(R.string.ai_badge);
        holder.tvAdmin.setVisibility(member.admin ? View.VISIBLE : View.GONE);

        boolean self = !TextUtils.isEmpty(selfUserId)
                && selfUserId.equals(member.userId);
        holder.tvMe.setVisibility(self ? View.VISIBLE : View.GONE);
        holder.vStatus.setBackgroundResource(member.online
                ? R.drawable.bg_status_online
                : R.drawable.bg_status_offline);

        boolean showAction = actionListener != null
                && actionListener.showAction(member);
        holder.tvAction.setVisibility(showAction ? View.VISIBLE : View.GONE);
        if (showAction) {
            holder.tvAction.setText(R.string.admin_moderation_manage);
            holder.tvAction.setOnClickListener(
                    v -> actionListener.onAction(member));
        } else {
            holder.tvAction.setOnClickListener(null);
        }
    }

    private void bindAvatar(AvatarView avatar, Member member) {
        avatar.setAvatar(member.nickname, null);
        String token = member.userId + "|" + member.avatarVersion;
        avatar.setTag(token);
        if (avatarLoader == null || member.userId == null) {
            return;
        }
        avatarLoader.load(
                sessionId,
                member.userId,
                member.avatarVersion,
                member.nickname,
                bitmap -> {
                    if (token.equals(avatar.getTag())) {
                        avatar.setAvatar(member.nickname, bitmap);
                    }
                }
        );
    }

    @Override
    public int getItemCount() {
        return members.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final AvatarView tvAvatar;
        final TextView tvName;
        final TextView tvUsername;
        final TextView tvAi;
        final TextView tvAdmin;
        final TextView tvMe;
        final View vStatus;
        final TextView tvAction;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            tvAvatar = itemView.findViewById(R.id.tv_member_avatar);
            tvName = itemView.findViewById(R.id.tv_member_name);
            tvUsername = itemView.findViewById(R.id.tv_member_username);
            tvAi = itemView.findViewById(R.id.tv_member_ai);
            tvAdmin = itemView.findViewById(R.id.tv_member_admin);
            tvMe = itemView.findViewById(R.id.tv_member_me);
            vStatus = itemView.findViewById(R.id.v_member_status);
            tvAction = itemView.findViewById(R.id.tv_member_action);
        }
    }
}
