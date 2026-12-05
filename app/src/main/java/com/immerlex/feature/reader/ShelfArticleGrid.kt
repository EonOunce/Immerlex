package com.immerlex.feature.reader

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.immerlex.app.R
import com.immerlex.app.ui.ImmerlexColors
import com.immerlex.core.corpus.CorpusArticleSummary

/**
 * 书架上的「外刊」一组：点开进原文页，右上角「管理」去语料管理页导新的一篇。
 * 一篇没有时仍然摆出这一组——阅读页是原文页唯一不绕路的入口，藏起来就没人找得到。
 */
internal fun LazyGridScope.articleSection(
    articles: List<CorpusArticleSummary>,
    dark: Boolean,
    onOpenArticle: (Long) -> Unit,
    onManage: () -> Unit,
) {
    item(span = { GridItemSpan(maxLineSpan) }) {
        SectionHeader(
            stringResource(R.string.shelf_articles),
            stringResource(R.string.shelf_articles_manage),
            onManage,
        )
    }
    if (articles.isEmpty()) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            EmptyArticles()
        }
    } else {
        items(articles, key = { "article:${it.id}" }) { article ->
            ShelfCard(
                label = article.title,
                meta = stringResource(R.string.shelf_article_meta, article.sentenceCount),
                seed = article.title,
                dark = dark,
                current = false,
                onClick = { onOpenArticle(article.id) },
            )
        }
    }
}

@Composable
private fun EmptyArticles() {
    Text(
        stringResource(R.string.shelf_articles_empty),
        style = MaterialTheme.typography.bodySmall,
        color = ImmerlexColors.Meta,
        modifier = Modifier.padding(vertical = 8.dp),
    )
}
