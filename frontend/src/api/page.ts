// The page shape every list in the bank API uses (PageResponse, DESIGN §12).
// `page` counts from 0, as in the API; screens show it counting from 1.
export interface Page<T> {
  content: T[]
  page: number
  size: number
  totalElements: number
  totalPages: number
}
