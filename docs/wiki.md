# Haiagaru 日本語Wiki

- [導入と使い方](../使い方.md)
- [よくある質問](faq.md)
- [更新履歴](../CHANGELOG.md)

## 最新の正式版

[Haiagaru 1.86.0](https://github.com/areteruhiro/Haiagaru-Morphe/releases/tag/1.86.0)

### 修正

新しいHOME／スレ画面を起動してから旧Activityを閉じる順に変更しました。タブ切替のアニメーション省略が有効な場合は、Activity間も0ms遷移にします。

ローカルMPPビルド成功。191の実機での画面確認は未実施。


### 追加機能

したらばStormのバックアップから、板・スレのお気に入り、既読位置、保存レス、検索・キーワードグループ、NG設定、複雑なスレッドグループ条件、DATログを復元できるようにしました。復元したスレとログはChMate標準一覧へ登録します。

設定プリセットと初期化の対象を広げ、現在のプリセット名と変更印を揃えます。Siki同期でmachi.toのスレURLを扱えるようにし、同期バックアップへStormのオフラインログを含めます。投稿画面ではジェスチャーと文字入力・選択が競合しないようにします。

191ではツリー表示切替の前後で表示中のレス番号と画面位置を保持し、同じレスへ戻します。未読・履歴のタブ別並び順保持は242相当の既存動作を使います。226はMorpheのエキスパート設定でのみ選択できる実験対象にします。

WindowsでAndroid拡張とMPPをビルドしました。実機での191ツリー切替確認は未実施です。


### 改善

- Realmライブラリを圧縮してMPPを軽量化

Storm復元用RealmライブラリをMPP本体から分離しました。追加ZIPを選択した場合だけ4 ABIをSHA-256検証して生成APKに組み込みます。未選択時は他のHaiagaru機能を維持し、Storm復元には追加ライブラリが必要なことを表示します。

## 寄付による開発支援

開発の継続を支援していただける場合は、以下から寄付を受け付けています。

- [Amazon Gift Card](https://www.amazon.co.jp/gp/product/B004N3APGO) Send to (areteruhiro@gmail.com)
- [PayPay](https://qr.paypay.ne.jp/p2p01_G2Yxqr33oRElpZsD)
