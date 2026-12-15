# Haiagaru 日本語Wiki

- [導入と使い方](../使い方.md)
- [よくある質問](faq.md)
- [更新履歴](../CHANGELOG.md)

## 最新の正式版

[Haiagaru 1.76.3](https://github.com/areteruhiro/Haiagaru-Morphe/releases/tag/1.76.3)

### 改善

- ChMate UIとHaiagaru UIの全体検索で、カテゴリを順次読み込み、見つかった設定から表示します。ChMate UIでは読み込み中に同じカテゴリの設定行を繰り返し組み立てる処理を省きます。
- Haiagaru UIでは設定トップを開くときの個別設定の照合を省き、カテゴリへ移動したときは画面を描画してから設定項目を生成します。
- Haiagaru UIを閉じる際のスレ・板一覧の再描画を画面遷移の後にまとめ、戻る操作の処理から分離します。
