import api from "./index";

function uniqueIds(values) {
  return [...new Set(values.map(Number).filter(Number.isFinite))];
}

export function postsFromActivity(pageData, type) {
  return (pageData?.records || [])
    .filter((relation) => relation?.post)
    .map((relation) => ({
      ...relation.post,
      interactionAt: relation.interactedAt,
      viewerLiked: type === "likes",
      viewerFavorited: type === "favorites",
    }));
}

export async function hydratePostAuthors(posts) {
  if (!posts.length) return posts;
  const ids = uniqueIds(posts.map((post) => post.authorId));
  if (!ids.length) return posts;

  try {
    const response = await api.get("/api/user/batch", { params: { ids: ids.join(",") } });
    if (response.code !== 0) return posts;
    const users = new Map((response.data || []).map((user) => [Number(user.id), user]));
    return posts.map((post) => {
      const author = users.get(Number(post.authorId));
      if (!author) return post;
      return {
        ...post,
        authorName: author.displayName,
        authorAvatar: author.avatar,
        authorPosition: author.position,
      };
    });
  } catch (_) {
    return posts;
  }
}

export async function attachInteractionStatus(posts) {
  if (!posts.length) return posts;
  const ids = uniqueIds(posts.map((post) => post.id));
  if (!ids.length) return posts;

  try {
    const response = await api.get("/api/post/interactions", {
      params: { ids: ids.join(",") },
    });
    if (response.code !== 0) return posts;
    const status = response.data || {};
    return posts.map((post) => {
      const item = status[post.id] || status[String(post.id)] || {};
      return {
        ...post,
        viewerLiked: Boolean(item.liked),
        viewerFavorited: Boolean(item.favorited),
      };
    });
  } catch (_) {
    return posts;
  }
}

export function applyInteraction(posts, event) {
  return posts.map((post) => {
    if (Number(post.id) !== Number(event.postId)) return post;
    return {
      ...post,
      likeCount: event.likeCount,
      favoriteCount: event.favoriteCount,
      viewerLiked: event.liked,
      viewerFavorited: event.favorited,
    };
  });
}
