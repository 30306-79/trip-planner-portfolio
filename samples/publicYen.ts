// 共有画面の表示関数。費用の計算はサーバー側で完了している。
export const publicYen = (value: number | null) => value === null ? '未算出' : `${value.toLocaleString('ja-JP')}円`
